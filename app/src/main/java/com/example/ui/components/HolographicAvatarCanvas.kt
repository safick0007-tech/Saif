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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.voice.VisemeShape
import com.example.ui.theme.JarvisModelGender
import com.example.ui.theme.JarvisThemeModel
import com.example.ui.theme.JarvisThemePalette
import com.example.ui.theme.LocalJarvisPalette
import com.example.viewmodel.ReactorState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Process-scoped cache for the luminance-keyed transparent 3D holographic wireframe head bitmap
 * used by Model 1 (Classic JARVIS) so switching tabs or recomposing has zero decode overhead.
 */
private object HoloHeadBitmapCache {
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
            val loaded = decodeAndKeyHologram(context)
            cachedBitmap = loaded
            loaded
        }
    }

    private fun decodeAndKeyHologram(context: Context): ImageBitmap? {
        return try {
            val targetSize = 512
            val boundsOpts = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeResource(
                context.resources,
                R.drawable.img_holo_jarvis_head,
                boundsOpts
            )
            var sampleSize = 1
            while ((boundsOpts.outWidth / (sampleSize * 2)) >= targetSize &&
                (boundsOpts.outHeight / (sampleSize * 2)) >= targetSize
            ) {
                sampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inSampleSize = sampleSize
            }
            val raw = BitmapFactory.decodeResource(
                context.resources,
                R.drawable.img_holo_jarvis_head,
                opts
            ) ?: return null

            val scaled = if (raw.width > targetSize || raw.height > targetSize) {
                Bitmap.createScaledBitmap(raw, targetSize, targetSize, true).also {
                    if (it !== raw) raw.recycle()
                }
            } else {
                raw
            }

            val w = scaled.width
            val h = scaled.height
            val pixels = IntArray(w * h)
            scaled.getPixels(pixels, 0, w, 0, 0, w, h)

            val blackFloor = 10
            val denom = 255 - blackFloor

            for (y in 0 until h) {
                val yNorm = y.toFloat() / h.toFloat()
                val bottomFade = if (yNorm > 0.90f) {
                    ((1f - yNorm) / 0.10f).coerceIn(0f, 1f)
                } else {
                    1f
                }

                val rowOffset = y * w
                for (x in 0 until w) {
                    val idx = rowOffset + x
                    val c = pixels[idx]
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF

                    val maxC = max(r, max(g, b))
                    if (maxC <= blackFloor) {
                        pixels[idx] = 0
                    } else {
                        val rawAlpha = ((maxC - blackFloor) * 255) / denom
                        val boostedAlpha = min(255, (rawAlpha * 1.12f * bottomFade).roundToInt())
                        val invScale = 255f / maxC.toFloat()
                        val nr = min(255, (r * invScale).roundToInt())
                        val ng = min(255, (g * invScale).roundToInt())
                        val nb = min(255, (b * invScale).roundToInt())
                        pixels[idx] = (boostedAlpha shl 24) or (nr shl 16) or (ng shl 8) or nb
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

@Composable
fun HolographicAvatarCanvas(
    reactorState: ReactorState,
    visemeLevel: Float,
    visemeShape: VisemeShape,
    modifier: Modifier = Modifier
) {
    val palette = LocalJarvisPalette.current
    val model = palette.model
    val context = LocalContext.current
    val cd = stringResource(R.string.cd_avatar_hologram)
    val headBitmapState by produceState(
        initialValue = HoloHeadBitmapCache.getCached(),
        key1 = context
    ) {
        if (value == null) {
            value = HoloHeadBitmapCache.loadAsync(context)
        }
    }
    val headBitmap = headBitmapState

    val customFaceBitmap by produceState(
        initialValue = ThemeArtworkCache.getCachedFace(model),
        key1 = model,
        key2 = context
    ) {
        value = ThemeArtworkCache.getCachedFace(model)
            ?: ThemeArtworkCache.loadFaceAsync(context, model)
    }

    val transition = rememberInfiniteTransition(label = "holo_avatar")

    // Subtle 3D holographic head turn (perspective yaw sway)
    val yawDegrees by transition.animateFloat(
        initialValue = -5.2f,
        targetValue = 5.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "head_yaw_deg"
    )

    // Delicate vertical floating breath
    val floatOffset by transition.animateFloat(
        initialValue = -2.2f,
        targetValue = 2.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "head_float"
    )

    // Holographic vertical laser scanline sweep
    val scanLineY by transition.animateFloat(
        initialValue = 0.04f,
        targetValue = 0.94f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "scanline"
    )

    // Natural eye-blink cadence
    val blinkCycle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "blink"
    )

    // Subtle hologram shimmer pulse
    val hologramPulse by transition.animateFloat(
        initialValue = 0.90f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "holo_pulse"
    )

    // Continuous sine-wave physics phase for flowing female hair, bubbles, and Aero lip soundwave
    val flowPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "hair_flow_phase"
    )

    val smoothMouth by animateFloatAsState(
        targetValue = if (reactorState == ReactorState.SPEAKING) visemeLevel.coerceIn(0.10f, 1f) else 0f,
        animationSpec = spring(stiffness = 440f, dampingRatio = 0.65f),
        label = "mouth_open"
    )

    val isBlinking = blinkCycle in 0.945f..0.982f
    val stateTint: ColorFilter? = when (reactorState) {
        ReactorState.THINKING -> ColorFilter.tint(
            palette.primaryBright,
            BlendMode.Modulate
        )
        else -> null
    }

    Box(
        modifier = modifier
            .semantics { contentDescription = cd }
            .graphicsLayer {
                rotationY = yawDegrees
                translationY = floatOffset * density
                cameraDistance = 14f * density
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Keep the head's exact square proportions centered so wide containers (for Aero Glow hair & wave)
            // never shift or distort the head size or position relative to Classic JARVIS.
            val faceSize = min(size.width, size.height)
            val fx0 = (size.width - faceSize) * 0.5f
            val fy0 = (size.height - faceSize) * 0.5f
            val cx = size.width * 0.5f
            val h = faceSize

            // Helper lambda for normalized face coordinates inside the exact centered square
            fun pt(nx: Float, ny: Float): Offset = Offset(fx0 + faceSize * nx, fy0 + faceSize * ny)

            // Subtle jaw drop motion synced to real-time voice amplitude
            val jawDrop = faceSize * 0.028f * smoothMouth

            // 1. Ambient Hologram Aura Behind Head
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.headWirePrimary.copy(alpha = if (reactorState == ReactorState.SPEAKING) 0.25f else 0.14f),
                        Color.Transparent
                    ),
                    center = pt(0.50f, 0.46f),
                    radius = faceSize * 0.50f
                ),
                radius = faceSize * 0.50f,
                center = pt(0.50f, 0.46f)
            )

            // 1A. Exact 100% Original Uploaded Theme Face Artwork (Aero Glow, FRIDAY Rose,
            // Nova Violet, Aurora Pearl, Stealth Shadow) with live voice glow & scanline
            if (ThemeArtworkCache.hasCustomArtwork(model)) {
                val exactFace = customFaceBitmap
                if (exactFace != null) {
                    val imgAspect = exactFace.width.toFloat() / exactFace.height.toFloat().coerceAtLeast(1f)
                    val drawW: Float
                    val drawH: Float
                    if (model == JarvisThemeModel.AERO_GLOW) {
                        val fitW = min(size.width, size.height * imgAspect)
                        drawW = fitW
                        drawH = fitW / imgAspect
                    } else {
                        val desiredH = size.height
                        val desiredW = desiredH * imgAspect
                        if (desiredW <= size.width) {
                            drawW = desiredW
                            drawH = desiredH
                        } else {
                            drawW = size.width
                            drawH = size.width / imgAspect
                        }
                    }

                    val dstX = ((size.width - drawW) * 0.5f).roundToInt()
                    val dstY = (size.height - drawH).roundToInt().coerceAtLeast(0)

                    drawImage(
                        image = exactFace,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(exactFace.width, exactFace.height),
                        dstOffset = IntOffset(dstX, dstY),
                        dstSize = IntSize(
                            drawW.roundToInt().coerceAtLeast(1),
                            drawH.roundToInt().coerceAtLeast(1)
                        ),
                        alpha = hologramPulse,
                        colorFilter = stateTint,
                        filterQuality = FilterQuality.High
                    )

                    // Subtle live voice-synced lip/waveform luminance pulse when speaking
                    if (smoothMouth > 0.05f) {
                        if (model == JarvisThemeModel.AERO_GLOW) {
                            val waveY = dstY + drawH * 0.77f
                            val waveHalfW = drawW * (0.28f + smoothMouth * 0.14f)
                            drawLine(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        palette.accentBright.copy(alpha = (0.36f + smoothMouth * 0.48f).coerceIn(0f, 0.9f)),
                                        Color.White.copy(alpha = (0.45f + smoothMouth * 0.45f).coerceIn(0f, 0.95f)),
                                        palette.primaryBright.copy(alpha = (0.36f + smoothMouth * 0.48f).coerceIn(0f, 0.9f)),
                                        Color.Transparent
                                    ),
                                    startX = cx - waveHalfW,
                                    endX = cx + waveHalfW
                                ),
                                start = Offset(cx - waveHalfW, waveY),
                                end = Offset(cx + waveHalfW, waveY),
                                strokeWidth = (1.6f + smoothMouth * 2.2f).dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        } else {
                            val lipCenter = Offset(cx, dstY + drawH * 0.72f)
                            val lipRadius = drawW * (0.11f + smoothMouth * 0.06f)
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = (0.26f + smoothMouth * 0.36f).coerceIn(0f, 0.72f)),
                                        palette.primaryBright.copy(alpha = (0.18f + smoothMouth * 0.28f).coerceIn(0f, 0.55f)),
                                        Color.Transparent
                                    ),
                                    center = lipCenter,
                                    radius = lipRadius
                                ),
                                radius = lipRadius,
                                center = lipCenter
                            )
                        }
                    }

                    // Delicate sweeping holographic scanline across the face silhouette
                    val scanPosY = dstY + drawH * scanLineY
                    val scanHalfWidth = min(drawW * 0.34f, faceSize * 0.36f)
                    drawLine(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                palette.headWireBright.copy(alpha = 0.36f),
                                Color.Transparent
                            ),
                            startX = cx - scanHalfWidth,
                            endX = cx + scanHalfWidth
                        ),
                        start = Offset(cx - scanHalfWidth, scanPosY),
                        end = Offset(cx + scanHalfWidth, scanPosY),
                        strokeWidth = 1.0.dp.toPx()
                    )
                }
                return@Canvas
            }

            // 2. Back-Layer Flowing Hair (for Female Models so strands sweep gracefully behind shoulders)
            when (model) {
                JarvisThemeModel.FRIDAY_ROSE -> drawPartedFlowingHair(
                    fx0 = fx0,
                    fy0 = fy0,
                    faceSize = faceSize,
                    flowPhase = flowPhase,
                    speechEnergy = smoothMouth,
                    palette = palette,
                    isBackLayer = true,
                    silkMode = false
                )
                JarvisThemeModel.AURORA_PEARL -> drawPartedFlowingHair(
                    fx0 = fx0,
                    fy0 = fy0,
                    faceSize = faceSize,
                    flowPhase = flowPhase,
                    speechEnergy = smoothMouth,
                    palette = palette,
                    isBackLayer = true,
                    silkMode = true
                )
                JarvisThemeModel.AERO_GLOW -> drawAeroWindBlownHair(
                    fx0 = fx0,
                    fy0 = fy0,
                    faceSize = faceSize,
                    canvasWidth = size.width,
                    flowPhase = flowPhase,
                    speechEnergy = smoothMouth,
                    palette = palette,
                    isBackLayer = true
                )
                else -> Unit
            }

            // 3. Sculpted Dark Translucent Head & Neck Silhouette Backing
            val isFemale = model.gender == JarvisModelGender.FEMALE
            val cheekX = if (isFemale) 0.725f else 0.75f
            val jawX = if (isFemale) 0.625f else 0.66f
            val chinY = (0.845f * faceSize + jawDrop) / faceSize

            val headBackPath = Path().apply {
                moveTo(cx, fy0 + h * 0.06f)
                cubicTo(fx0 + faceSize * 0.72f, fy0 + h * 0.06f, fx0 + faceSize * (cheekX + 0.03f), fy0 + h * 0.25f, fx0 + faceSize * cheekX, fy0 + h * 0.48f)
                cubicTo(fx0 + faceSize * (jawX + 0.07f), fy0 + h * 0.67f, fx0 + faceSize * jawX, fy0 + h * 0.80f, fx0 + faceSize * 0.58f, fy0 + h * chinY)
                lineTo(fx0 + faceSize * 0.68f, fy0 + h * 0.97f)
                lineTo(fx0 + faceSize * 0.32f, fy0 + h * 0.97f)
                lineTo(fx0 + faceSize * 0.42f, fy0 + h * chinY)
                cubicTo(fx0 + faceSize * (1f - jawX), fy0 + h * 0.80f, fx0 + faceSize * (1f - jawX - 0.07f), fy0 + h * 0.67f, fx0 + faceSize * (1f - cheekX), fy0 + h * 0.48f)
                cubicTo(fx0 + faceSize * (1f - cheekX - 0.03f), fy0 + h * 0.25f, fx0 + faceSize * 0.28f, fy0 + h * 0.06f, cx, fy0 + h * 0.06f)
                close()
            }
            drawPath(
                path = headBackPath,
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.headBackTop,
                        palette.headBackMid,
                        palette.bgDeep.copy(alpha = 0.62f),
                        Color.Transparent
                    ),
                    center = pt(0.50f, 0.46f),
                    radius = h * 0.56f
                )
            )

            // 4. Primary 3D Holographic Face Renderer (Classic Bitmap for Model 1; Procedural 3D Wireframe for Models 2-7)
            if (model == JarvisThemeModel.CLASSIC_JARVIS && headBitmap != null) {
                drawImage(
                    image = headBitmap,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(headBitmap.width, headBitmap.height),
                    dstOffset = IntOffset(fx0.roundToInt(), fy0.roundToInt()),
                    dstSize = IntSize(faceSize.roundToInt(), faceSize.roundToInt()),
                    alpha = hologramPulse,
                    colorFilter = stateTint,
                    filterQuality = FilterQuality.High
                )
                drawClassicEyeOverlay(
                    fx0 = fx0,
                    fy0 = fy0,
                    faceSize = faceSize,
                    isBlinking = isBlinking,
                    reactorState = reactorState,
                    palette = palette
                )
            } else {
                drawProcedural3DWireframeFace(
                    model = model,
                    palette = palette,
                    fx0 = fx0,
                    fy0 = fy0,
                    faceSize = faceSize,
                    jawDrop = jawDrop,
                    smoothMouth = smoothMouth,
                    visemeShape = visemeShape,
                    isBlinking = isBlinking,
                    reactorState = reactorState,
                    hologramPulse = hologramPulse,
                    flowPhase = flowPhase
                )
            }

            // 5. Real-Time Audio-Reactive Lip-Sync & Viseme Rig (ALL 7 models!)
            drawAnimatedLipSyncRig(
                model = model,
                palette = palette,
                fx0 = fx0,
                fy0 = fy0,
                faceSize = faceSize,
                canvasWidth = size.width,
                smoothMouth = smoothMouth,
                visemeShape = visemeShape,
                jawDrop = jawDrop,
                flowPhase = flowPhase,
                isSpeaking = reactorState == ReactorState.SPEAKING
            )

            // 6. Front-Layer Flowing Hair Strands & Aero Glossy Orbiting Bubbles
            when (model) {
                JarvisThemeModel.FRIDAY_ROSE -> drawPartedFlowingHair(
                    fx0 = fx0,
                    fy0 = fy0,
                    faceSize = faceSize,
                    flowPhase = flowPhase,
                    speechEnergy = smoothMouth,
                    palette = palette,
                    isBackLayer = false,
                    silkMode = false
                )
                JarvisThemeModel.AURORA_PEARL -> drawPartedFlowingHair(
                    fx0 = fx0,
                    fy0 = fy0,
                    faceSize = faceSize,
                    flowPhase = flowPhase,
                    speechEnergy = smoothMouth,
                    palette = palette,
                    isBackLayer = false,
                    silkMode = true
                )
                JarvisThemeModel.AERO_GLOW -> {
                    drawAeroWindBlownHair(
                        fx0 = fx0,
                        fy0 = fy0,
                        faceSize = faceSize,
                        canvasWidth = size.width,
                        flowPhase = flowPhase,
                        speechEnergy = smoothMouth,
                        palette = palette,
                        isBackLayer = false
                    )
                    drawAeroFaceBubbles(
                        fx0 = fx0,
                        fy0 = fy0,
                        faceSize = faceSize,
                        canvasWidth = size.width,
                        flowPhase = flowPhase,
                        speechEnergy = smoothMouth
                    )
                }
                else -> Unit
            }

            // 7. Delicate Sweeping Holographic Scanline confined cleanly to the head width
            val scanPosY = fy0 + h * scanLineY
            val scanHalfWidth = when {
                scanLineY < 0.16f -> faceSize * 0.22f
                scanLineY < 0.65f -> faceSize * 0.30f
                else -> faceSize * 0.22f
            }
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        palette.headWireBright.copy(alpha = 0.44f),
                        Color.Transparent
                    ),
                    startX = cx - scanHalfWidth,
                    endX = cx + scanHalfWidth
                ),
                start = Offset(cx - scanHalfWidth, scanPosY),
                end = Offset(cx + scanHalfWidth, scanPosY),
                strokeWidth = 1.1.dp.toPx()
            )
        }
    }
}

private fun DrawScope.drawClassicEyeOverlay(
    fx0: Float,
    fy0: Float,
    faceSize: Float,
    isBlinking: Boolean,
    reactorState: ReactorState,
    palette: JarvisThemePalette
) {
    val leftEye = Offset(fx0 + faceSize * 0.378f, fy0 + faceSize * 0.422f)
    val rightEye = Offset(fx0 + faceSize * 0.622f, fy0 + faceSize * 0.422f)
    val eyeRadiusW = faceSize * 0.068f

    if (isBlinking) {
        listOf(leftEye, rightEye).forEach { eye ->
            drawLine(
                color = palette.primaryBright.copy(alpha = 0.85f),
                start = Offset(eye.x - eyeRadiusW, eye.y),
                end = Offset(eye.x + eyeRadiusW, eye.y),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    } else if (reactorState != ReactorState.IDLE) {
        val eyeGlowColor = when (reactorState) {
            ReactorState.THINKING -> palette.accentBright
            ReactorState.SPEAKING -> palette.primaryBright
            else -> palette.primary
        }
        listOf(leftEye, rightEye).forEach { eye ->
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        eyeGlowColor.copy(alpha = 0.58f),
                        eyeGlowColor.copy(alpha = 0.16f),
                        Color.Transparent
                    ),
                    center = eye,
                    radius = eyeRadiusW * 0.95f
                ),
                radius = eyeRadiusW * 0.95f,
                center = eye
            )
        }
    }
}

/**
 * High-precision procedural 3D holographic wireframe head renderer for Models 2–7.
 * Produces distinct male armored/low-poly geometry (Crimson Armor, Stealth Shadow) and
 * graceful anatomical female geometry (FRIDAY Rose, Nova Violet, Aurora Pearl, Aero Glow)
 * with latitude/longitude wireframe topology, anatomical landmarks, and live jaw articulation.
 */
private fun DrawScope.drawProcedural3DWireframeFace(
    model: JarvisThemeModel,
    palette: JarvisThemePalette,
    fx0: Float,
    fy0: Float,
    faceSize: Float,
    jawDrop: Float,
    smoothMouth: Float,
    visemeShape: VisemeShape,
    isBlinking: Boolean,
    reactorState: ReactorState,
    hologramPulse: Float,
    flowPhase: Float
) {
    val isFemale = model.gender == JarvisModelGender.FEMALE
    val cx = fx0 + faceSize * 0.50f
    val wirePrimary = palette.headWirePrimary.copy(alpha = 0.86f * hologramPulse)
    val wireSoft = palette.headWirePrimary.copy(alpha = 0.34f * hologramPulse)
    val wireBright = palette.headWireBright.copy(alpha = 0.94f * hologramPulse)
    val fineStroke = 0.85.dp.toPx()
    val outlineStroke = 1.45.dp.toPx()

    // Half-width profile function along vertical height t in [0..1]
    fun headHalfWidth(t: Float): Float {
        return if (isFemale) {
            when {
                t < 0.22f -> faceSize * (0.04f + sin((t / 0.22f) * PI / 2.0).toFloat() * 0.225f)
                t < 0.52f -> faceSize * (0.265f - (t - 0.22f) * 0.12f)
                t < 0.80f -> faceSize * (0.229f - ((t - 0.52f) / 0.28f) * 0.138f)
                else -> faceSize * (0.091f * (1f - ((t - 0.80f) / 0.08f).coerceIn(0f, 0.92f)))
            }
        } else {
            // Chiseled broader male cranium & stronger angular jaw
            when {
                t < 0.20f -> faceSize * (0.05f + sin((t / 0.20f) * PI / 2.0).toFloat() * 0.238f)
                t < 0.54f -> faceSize * (0.288f - (t - 0.20f) * 0.08f)
                t < 0.77f -> faceSize * (0.261f - ((t - 0.54f) / 0.23f) * 0.132f)
                else -> faceSize * (0.129f * (1f - ((t - 0.77f) / 0.10f).coerceIn(0f, 0.88f)))
            }
        }
    }

    fun yPos(t: Float): Float {
        // Lower face smoothly drops with real-time speech jaw articulation
        val jawShift = if (t > 0.62f) jawDrop * ((t - 0.62f) / 0.26f).coerceIn(0f, 1f) else 0f
        return fy0 + faceSize * (0.085f + t * 0.77f) + jawShift
    }

    // 1. Subtle Holographic Neck & Collarbone Wireframe Grid
    val neckTopY = yPos(0.86f)
    val neckBotY = fy0 + faceSize * 0.975f
    val neckTopHalfW = faceSize * (if (isFemale) 0.105f else 0.135f)
    val neckBotHalfW = faceSize * (if (isFemale) 0.21f else 0.245f)

    for (k in -3..3) {
        val frac = k / 3f
        val x1 = cx + neckTopHalfW * frac
        val x2 = cx + neckBotHalfW * frac
        val neckLine = Path().apply {
            moveTo(x1, neckTopY)
            quadraticTo(cx + neckTopHalfW * frac * 1.05f, (neckTopY + neckBotY) * 0.55f, x2, neckBotY)
        }
        drawPath(
            path = neckLine,
            brush = Brush.verticalGradient(
                colors = listOf(wireSoft.copy(alpha = 0.45f), Color.Transparent),
                startY = neckTopY,
                endY = neckBotY
            ),
            style = Stroke(width = fineStroke)
        )
    }
    for (r in 1..4) {
        val f = r / 5f
        val ny = neckTopY + (neckBotY - neckTopY) * f
        val nw = neckTopHalfW + (neckBotHalfW - neckTopHalfW) * f
        val alpha = (0.42f * (1f - f * 0.75f)).coerceIn(0.06f, 0.45f)
        val ring = Path().apply {
            moveTo(cx - nw, ny)
            quadraticTo(cx, ny + faceSize * 0.025f, cx + nw, ny)
        }
        drawPath(ring, color = palette.headWirePrimary.copy(alpha = alpha), style = Stroke(width = fineStroke))
    }

    // 2. Sculpted 3D Latitude Rings (Horizontal Anatomical Contours)
    val latSteps = if (model == JarvisThemeModel.STEALTH_SHADOW) 11 else 15
    for (i in 1 until latSteps) {
        val t = i / latSteps.toFloat()
        val y = yPos(t)
        val hw = headHalfWidth(t)
        val archLift = when {
            t < 0.30f -> -faceSize * 0.026f * (1f - t / 0.30f)
            t in 0.35f..0.50f -> faceSize * 0.010f
            else -> faceSize * 0.028f * ((t - 0.50f) / 0.50f)
        }
        val latPath = Path().apply {
            moveTo(cx - hw, y)
            if (model == JarvisThemeModel.STEALTH_SHADOW) {
                // Low-poly angular faceted lines for Stealth Shadow
                lineTo(cx - hw * 0.46f, y + archLift * 0.7f)
                lineTo(cx, y + archLift)
                lineTo(cx + hw * 0.46f, y + archLift * 0.7f)
                lineTo(cx + hw, y)
            } else {
                quadraticTo(cx, y + archLift, cx + hw, y)
            }
        }
        drawPath(
            path = latPath,
            color = if (i % 3 == 0) wirePrimary.copy(alpha = 0.55f) else wireSoft,
            style = Stroke(width = fineStroke)
        )
    }

    // 3. Sculpted 3D Longitude Meridians (Vertical Cheek/Brow/Nose Flow Lines)
    val meridianFractions = if (model == JarvisThemeModel.STEALTH_SHADOW) {
        listOf(-0.82f, -0.52f, -0.24f, 0f, 0.24f, 0.52f, 0.82f)
    } else {
        listOf(-0.88f, -0.68f, -0.46f, -0.24f, 0f, 0.24f, 0.46f, 0.68f, 0.88f)
    }
    meridianFractions.forEach { frac ->
        val mPath = Path()
        val steps = 16
        for (s in 0..steps) {
            val t = s / steps.toFloat()
            val y = yPos(t)
            val hw = headHalfWidth(t)
            val px = cx + hw * frac
            if (s == 0) mPath.moveTo(px, y) else mPath.lineTo(px, y)
        }
        val isCenter = frac == 0f
        drawPath(
            path = mPath,
            color = if (isCenter) wirePrimary.copy(alpha = 0.52f) else wireSoft,
            style = Stroke(width = fineStroke)
        )
    }

    // 4. Outer Luminous Face & Cranium Silhouette Contour
    val silhouette = Path()
    val sSteps = 22
    for (s in 0..sSteps) {
        val t = s / sSteps.toFloat()
        val px = cx + headHalfWidth(t)
        val py = yPos(t)
        if (s == 0) silhouette.moveTo(px, py) else silhouette.lineTo(px, py)
    }
    for (s in sSteps downTo 0) {
        val t = s / sSteps.toFloat()
        val px = cx - headHalfWidth(t)
        val py = yPos(t)
        silhouette.lineTo(px, py)
    }
    silhouette.close()

    // Soft neon bloom under silhouette outline
    drawPath(
        path = silhouette,
        color = palette.headWirePrimary.copy(alpha = 0.30f * hologramPulse),
        style = Stroke(width = 4.2.dp.toPx())
    )
    drawPath(
        path = silhouette,
        brush = Brush.verticalGradient(
            colors = listOf(wireBright, wirePrimary, palette.headWirePrimary.copy(alpha = 0.72f)),
            startY = fy0,
            endY = fy0 + faceSize
        ),
        style = Stroke(width = outlineStroke)
    )

    // Subtle holographic ears
    listOf(-1f, 1f).forEach { side ->
        val ex = cx + side * headHalfWidth(0.47f)
        val earPath = Path().apply {
            moveTo(ex, yPos(0.41f))
            quadraticTo(ex + side * faceSize * 0.042f, yPos(0.48f), ex - side * faceSize * 0.005f, yPos(0.56f))
        }
        drawPath(earPath, color = wirePrimary.copy(alpha = 0.65f), style = Stroke(width = 1.1.dp.toPx()))
    }

    // 5. Model-Specific Facial Cybernetics & Armor Geometry
    when (model) {
        JarvisThemeModel.CRIMSON_ARMOR -> {
            // Iron Man Armored Faceplate Seams & Cheek Gold Plates
            val plateGold = palette.accentBright.copy(alpha = 0.90f)
            val maskPath = Path().apply {
                moveTo(cx - faceSize * 0.14f, yPos(0.14f))
                lineTo(cx - faceSize * 0.18f, yPos(0.32f))
                lineTo(cx - faceSize * 0.22f, yPos(0.49f))
                lineTo(cx - faceSize * 0.17f, yPos(0.70f))
                lineTo(cx - faceSize * 0.09f, yPos(0.82f))
                lineTo(cx + faceSize * 0.09f, yPos(0.82f))
                lineTo(cx + faceSize * 0.17f, yPos(0.70f))
                lineTo(cx + faceSize * 0.22f, yPos(0.49f))
                lineTo(cx + faceSize * 0.18f, yPos(0.32f))
                lineTo(cx + faceSize * 0.14f, yPos(0.14f))
            }
            drawPath(maskPath, color = plateGold, style = Stroke(width = 1.6.dp.toPx()))
            // Forehead center armor ridge
            drawLine(
                color = plateGold,
                start = Offset(cx - faceSize * 0.06f, yPos(0.14f)),
                end = Offset(cx - faceSize * 0.04f, yPos(0.32f)),
                strokeWidth = 1.3.dp.toPx()
            )
            drawLine(
                color = plateGold,
                start = Offset(cx + faceSize * 0.06f, yPos(0.14f)),
                end = Offset(cx + faceSize * 0.04f, yPos(0.32f)),
                strokeWidth = 1.3.dp.toPx()
            )
        }
        JarvisThemeModel.STEALTH_SHADOW -> {
            // Sharp diagonal low-poly triangulation facets on cheeks & temples
            listOf(-1f, 1f).forEach { side ->
                drawLine(wirePrimary.copy(alpha = 0.65f), Offset(cx + side * faceSize * 0.12f, yPos(0.24f)), Offset(cx + side * faceSize * 0.24f, yPos(0.45f)), fineStroke)
                drawLine(wirePrimary.copy(alpha = 0.65f), Offset(cx + side * faceSize * 0.24f, yPos(0.45f)), Offset(cx + side * faceSize * 0.14f, yPos(0.68f)), fineStroke)
                drawLine(wirePrimary.copy(alpha = 0.65f), Offset(cx + side * faceSize * 0.14f, yPos(0.68f)), Offset(cx, yPos(0.84f)), fineStroke)
            }
        }
        JarvisThemeModel.NOVA_VIOLET -> {
            // Cybernetic sci-fi panel seams & luminous cyan cheek telemetry traces
            val cyberCyan = palette.accentBright.copy(alpha = 0.88f)
            listOf(-1f, 1f).forEach { side ->
                val seam = Path().apply {
                    moveTo(cx + side * faceSize * 0.18f, yPos(0.24f))
                    lineTo(cx + side * faceSize * 0.12f, yPos(0.35f))
                    lineTo(cx + side * faceSize * 0.20f, yPos(0.55f))
                    lineTo(cx + side * faceSize * 0.13f, yPos(0.75f))
                }
                drawPath(seam, color = cyberCyan, style = Stroke(width = 1.15.dp.toPx()))
                // Glowing cheek data telemetry nodes
                val node1 = Offset(cx + side * faceSize * 0.165f, yPos(0.56f))
                val node2 = Offset(cx + side * faceSize * 0.135f, yPos(0.61f))
                drawCircle(color = cyberCyan, radius = 1.8.dp.toPx(), center = node1)
                drawCircle(color = palette.primaryBright, radius = 1.3.dp.toPx(), center = node2)
                drawLine(cyberCyan.copy(alpha = 0.7f), node1, node2, 0.9.dp.toPx())
            }
            // Forehead cosmic diamond crest
            val crestY = yPos(0.24f)
            val crest = Path().apply {
                moveTo(cx, crestY - faceSize * 0.032f)
                lineTo(cx + faceSize * 0.022f, crestY)
                lineTo(cx, crestY + faceSize * 0.032f)
                lineTo(cx - faceSize * 0.022f, crestY)
                close()
            }
            drawPath(crest, color = cyberCyan.copy(alpha = 0.45f))
            drawPath(crest, color = Color.White, style = Stroke(width = 1.dp.toPx()))
        }
        else -> Unit
    }

    // 6. Expressive Arched Eyebrows & Glowing Luminous Eyes (with Natural Blink!)
    val eyeY = yPos(0.435f)
    val eyeOffsetX = faceSize * (if (isFemale) 0.112f else 0.116f)
    val eyeHalfW = faceSize * (if (isFemale) 0.062f else 0.066f)
    val eyeHalfH = faceSize * (if (isFemale) 0.026f else 0.020f)
    val leftEye = Offset(cx - eyeOffsetX, eyeY)
    val rightEye = Offset(cx + eyeOffsetX, eyeY)

    // Eyebrows (arched gracefully for female models, strong angular brow for male models)
    listOf(-1f, 1f).forEach { side ->
        val ex = cx + side * eyeOffsetX
        val browLift = if (reactorState == ReactorState.SPEAKING) -faceSize * 0.008f * smoothMouth else 0f
        val browPath = Path().apply {
            moveTo(ex - side * eyeHalfW * 1.15f, eyeY - faceSize * 0.048f + browLift)
            quadraticTo(
                ex + side * eyeHalfW * 0.15f,
                eyeY - faceSize * (if (isFemale) 0.082f else 0.064f) + browLift,
                ex + side * eyeHalfW * 1.25f,
                eyeY - faceSize * 0.056f + browLift
            )
        }
        drawPath(
            path = browPath,
            color = wireBright,
            style = Stroke(width = if (isFemale) 1.4.dp.toPx() else 1.8.dp.toPx(), cap = StrokeCap.Round)
        )
    }

    // Eyes: Armored glowing visor slits for Crimson Armor, almond luminous eyes for others
    listOf(leftEye to -1f, rightEye to 1f).forEach { (eye, side) ->
        if (isBlinking && model != JarvisThemeModel.CRIMSON_ARMOR) {
            drawLine(
                color = wireBright,
                start = Offset(eye.x - eyeHalfW, eye.y),
                end = Offset(eye.x + eyeHalfW, eye.y),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round
            )
        } else if (model == JarvisThemeModel.CRIMSON_ARMOR) {
            // Iconic Iron Man Glowing Golden Optical Visor Slits
            val slit = Path().apply {
                moveTo(eye.x - side * eyeHalfW * 0.95f, eye.y + faceSize * 0.012f)
                lineTo(eye.x + side * eyeHalfW * 1.05f, eye.y - faceSize * 0.016f)
                lineTo(eye.x + side * eyeHalfW * 0.92f, eye.y + faceSize * 0.014f)
                lineTo(eye.x - side * eyeHalfW * 0.85f, eye.y + faceSize * 0.026f)
                close()
            }
            drawPath(slit, color = palette.accentBright.copy(alpha = 0.45f), style = Stroke(width = 5.dp.toPx()))
            drawPath(slit, color = Color(0xFFFFF8DC))
        } else {
            val upperLid = Path().apply {
                moveTo(eye.x - eyeHalfW, eye.y)
                quadraticTo(eye.x, eye.y - eyeHalfH * 1.35f, eye.x + eyeHalfW, eye.y)
            }
            val lowerLid = Path().apply {
                moveTo(eye.x - eyeHalfW, eye.y)
                quadraticTo(eye.x, eye.y + eyeHalfH * 1.15f, eye.x + eyeHalfW, eye.y)
            }
            val eyeFill = Path().apply {
                moveTo(eye.x - eyeHalfW, eye.y)
                quadraticTo(eye.x, eye.y - eyeHalfH * 1.35f, eye.x + eyeHalfW, eye.y)
                quadraticTo(eye.x, eye.y + eyeHalfH * 1.15f, eye.x - eyeHalfW, eye.y)
                close()
            }
            val irisColor = when (model) {
                JarvisThemeModel.NOVA_VIOLET -> palette.accentBright
                JarvisThemeModel.AERO_GLOW -> Color(0xFF72DAFF)
                else -> wireBright
            }
            drawPath(eyeFill, color = palette.bgDeep.copy(alpha = 0.72f))
            // Glowing iris + specular pupil pinpoint
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White, irisColor, palette.headWirePrimary.copy(alpha = 0.25f), Color.Transparent),
                    center = eye,
                    radius = eyeHalfH * 1.25f
                ),
                radius = eyeHalfH * 1.25f,
                center = eye
            )
            drawCircle(color = Color.White, radius = eyeHalfH * 0.36f, center = Offset(eye.x - eyeHalfH * 0.25f, eye.y - eyeHalfH * 0.2f))
            drawPath(upperLid, color = wireBright, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round))
            drawPath(lowerLid, color = wirePrimary.copy(alpha = 0.75f), style = Stroke(width = 1.05.dp.toPx(), cap = StrokeCap.Round))
        }
    }

    // 7. Sculpted Holographic Nose Bridge & Nostril Contour
    val noseTopY = yPos(0.41f)
    val noseTipY = yPos(0.605f)
    val noseW = faceSize * (if (isFemale) 0.042f else 0.052f)
    listOf(-1f, 1f).forEach { side ->
        val bridge = Path().apply {
            moveTo(cx + side * faceSize * 0.022f, noseTopY)
            quadraticTo(cx + side * faceSize * 0.018f, (noseTopY + noseTipY) * 0.52f, cx + side * noseW, noseTipY)
        }
        drawPath(bridge, color = wirePrimary.copy(alpha = 0.78f), style = Stroke(width = 1.05.dp.toPx(), cap = StrokeCap.Round))
    }
    val noseBase = Path().apply {
        moveTo(cx - noseW * 1.05f, noseTipY)
        quadraticTo(cx, noseTipY + faceSize * 0.026f, cx + noseW * 1.05f, noseTipY)
    }
    drawPath(noseBase, color = wireBright.copy(alpha = 0.85f), style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round))

    // 8. Resting Lip Contour (smoothly replaced/expanded by drawAnimatedLipSyncRig when speaking)
    if (smoothMouth <= 0.04f) {
        val mouthY = yPos(0.715f)
        val lipW = faceSize * (if (isFemale) 0.095f else 0.105f)
        val upperCupid = Path().apply {
            moveTo(cx - lipW, mouthY)
            quadraticTo(cx - lipW * 0.35f, mouthY - faceSize * 0.020f, cx, mouthY - faceSize * 0.009f)
            quadraticTo(cx + lipW * 0.35f, mouthY - faceSize * 0.020f, cx + lipW, mouthY)
        }
        val lowerCurve = Path().apply {
            moveTo(cx - lipW * 0.92f, mouthY + faceSize * 0.004f)
            quadraticTo(cx, mouthY + faceSize * (if (isFemale) 0.030f else 0.022f), cx + lipW * 0.92f, mouthY + faceSize * 0.004f)
        }
        drawPath(upperCupid, color = wireBright, style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round))
        drawPath(lowerCurve, color = wirePrimary.copy(alpha = 0.82f), style = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round))
        drawLine(
            color = wirePrimary.copy(alpha = 0.55f),
            start = Offset(cx - lipW * 0.82f, mouthY + faceSize * 0.003f),
            end = Offset(cx + lipW * 0.82f, mouthY + faceSize * 0.003f),
            strokeWidth = 0.8.dp.toPx()
        )
    }
}

/**
 * Real-Time Speaking Lip-Sync Rig for ALL 7 Models + Model 7 (Aero Glow)'s signature
 * luminous horizontal audio soundwave pulsing across her lips.
 */
private fun DrawScope.drawAnimatedLipSyncRig(
    model: JarvisThemeModel,
    palette: JarvisThemePalette,
    fx0: Float,
    fy0: Float,
    faceSize: Float,
    canvasWidth: Float,
    smoothMouth: Float,
    visemeShape: VisemeShape,
    jawDrop: Float,
    flowPhase: Float,
    isSpeaking: Boolean
) {
    val cx = fx0 + faceSize * 0.50f
    val mouthY = if (model == JarvisThemeModel.CLASSIC_JARVIS) {
        fy0 + faceSize * 0.668f
    } else {
        fy0 + faceSize * 0.635f + jawDrop * 0.55f
    }
    val mouthCenter = Offset(cx, mouthY)

    if (smoothMouth > 0.04f) {
        val widthScale = when (visemeShape) {
            VisemeShape.WIDE, VisemeShape.EE -> 1.15f
            VisemeShape.OH -> 0.68f
            VisemeShape.AH -> 0.96f
            VisemeShape.CLOSED -> 0.90f
        }
        val heightScale = when (visemeShape) {
            VisemeShape.AH -> 1.38f
            VisemeShape.OH -> 1.18f
            VisemeShape.WIDE -> 0.86f
            VisemeShape.EE -> 0.58f
            VisemeShape.CLOSED -> 0.12f
        }

        val mouthHalfW = faceSize * 0.095f * widthScale
        val mouthOpenH = (faceSize * 0.008f) + (faceSize * 0.038f * smoothMouth * heightScale)

        val cavityPath = Path().apply {
            moveTo(mouthCenter.x - mouthHalfW, mouthCenter.y)
            quadraticTo(mouthCenter.x, mouthCenter.y - mouthOpenH * 0.85f, mouthCenter.x + mouthHalfW, mouthCenter.y)
            quadraticTo(mouthCenter.x, mouthCenter.y + mouthOpenH * 1.18f, mouthCenter.x - mouthHalfW, mouthCenter.y)
            close()
        }

        drawPath(cavityPath, color = palette.bgDeep.copy(alpha = 0.80f))
        drawPath(
            cavityPath,
            brush = Brush.radialGradient(
                colors = listOf(
                    palette.headWireBright.copy(alpha = 0.72f * smoothMouth),
                    palette.accentBright.copy(alpha = 0.34f * smoothMouth),
                    Color.Transparent
                ),
                center = mouthCenter,
                radius = mouthHalfW * 1.15f
            )
        )

        val upperLip = Path().apply {
            moveTo(mouthCenter.x - mouthHalfW, mouthCenter.y)
            quadraticTo(mouthCenter.x, mouthCenter.y - mouthOpenH * 0.85f, mouthCenter.x + mouthHalfW, mouthCenter.y)
        }
        val lowerLip = Path().apply {
            moveTo(mouthCenter.x - mouthHalfW, mouthCenter.y)
            quadraticTo(mouthCenter.x, mouthCenter.y + mouthOpenH * 1.18f, mouthCenter.x + mouthHalfW, mouthCenter.y)
        }
        drawPath(upperLip, color = palette.headWireBright.copy(alpha = 0.95f), style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round))
        drawPath(lowerLip, color = palette.accentBright.copy(alpha = 0.88f), style = Stroke(width = 1.45.dp.toPx(), cap = StrokeCap.Round))
    }

    // Model 7 (Aero Glow): Signature Luminous Horizontal Audio Soundwave Stretching Across Her Lips!
    if (model == JarvisThemeModel.AERO_GLOW) {
        val waveHalfSpan = min(canvasWidth * 0.44f, faceSize * 0.72f)
        val waveEnergy = if (isSpeaking) (0.28f + smoothMouth * 0.92f) else 0.14f
        val maxAmp = faceSize * 0.072f * waveEnergy
        val steps = 48

        val outerWave = Path()
        val innerWave = Path()
        for (i in 0..steps) {
            val norm = (i / steps.toFloat()) * 2f - 1f // -1..1
            val x = cx + norm * waveHalfSpan
            // Taper smoothly to zero at both left & right tips, peaking directly over her lips
            val envelope = (1f - norm * norm).coerceIn(0f, 1f)
            val envSharp = envelope * envelope
            val harmonic1 = sin(norm * 14.0 + flowPhase * 2.6).toFloat()
            val harmonic2 = cos(norm * 23.0 - flowPhase * 3.4).toFloat() * 0.55f
            val y1 = mouthCenter.y + (harmonic1 + harmonic2) * maxAmp * envSharp
            val y2 = mouthCenter.y - (harmonic1 * 0.75f - harmonic2 * 0.5f) * maxAmp * 0.65f * envSharp
            if (i == 0) {
                outerWave.moveTo(x, y1)
                innerWave.moveTo(x, y2)
            } else {
                outerWave.lineTo(x, y1)
                innerWave.lineTo(x, y2)
            }
        }

        // Neon glow bloom behind lip waveform
        drawPath(
            path = outerWave,
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    Color(0xFF38B6FF).copy(alpha = 0.55f),
                    Color(0xFFFF88E6).copy(alpha = 0.65f),
                    Color(0xFF38B6FF).copy(alpha = 0.55f),
                    Color.Transparent
                ),
                startX = cx - waveHalfSpan,
                endX = cx + waveHalfSpan
            ),
            style = Stroke(width = 5.5.dp.toPx(), cap = StrokeCap.Round)
        )
        // Secondary harmonic cyan-pink filament
        drawPath(
            path = innerWave,
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    Color(0xFFFF9CE8).copy(alpha = 0.85f),
                    Color.White.copy(alpha = 0.90f),
                    Color(0xFF70D8FF).copy(alpha = 0.85f),
                    Color.Transparent
                ),
                startX = cx - waveHalfSpan,
                endX = cx + waveHalfSpan
            ),
            style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
        )
        // Razor-crisp luminous white-cyan core soundwave across lips
        drawPath(
            path = outerWave,
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    Color(0xFF9EE8FF),
                    Color.White,
                    Color(0xFFFFD8F4),
                    Color.Transparent
                ),
                startX = cx - waveHalfSpan,
                endX = cx + waveHalfSpan
            ),
            style = Stroke(width = 2.0.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

/**
 * Animated long parted flowing hair for FRIDAY Rose (Model 4) and silky wavy hair for Aurora Pearl (Model 6),
 * driven continuously by smooth sine-wave Bézier ribbon physics.
 */
private fun DrawScope.drawPartedFlowingHair(
    fx0: Float,
    fy0: Float,
    faceSize: Float,
    flowPhase: Float,
    speechEnergy: Float,
    palette: JarvisThemePalette,
    isBackLayer: Boolean,
    silkMode: Boolean
) {
    val cx = fx0 + faceSize * 0.50f
    val crownY = fy0 + faceSize * 0.06f
    val windBoost = 1f + speechEnergy * 0.65f
    val strandCount = if (isBackLayer) 7 else 5

    listOf(-1f, 1f).forEach { side ->
        for (i in 0 until strandCount) {
            val frac = i / strandCount.toFloat()
            val sway1 = sin(flowPhase + i * 0.65f + side * 0.8f).toFloat() * faceSize * 0.026f * windBoost
            val sway2 = cos(flowPhase * 1.15f + i * 0.9f).toFloat() * faceSize * 0.038f * windBoost
            val startX = cx + side * faceSize * (if (side < 0) 0.02f + frac * 0.08f else 0.01f + frac * 0.07f)
            val templeX = cx + side * faceSize * (0.26f + frac * (if (isBackLayer) 0.14f else 0.08f)) + sway1 * 0.5f
            val midX = cx + side * faceSize * (0.28f + frac * (if (isBackLayer) 0.17f else 0.10f)) + sway1
            val endX = cx + side * faceSize * (0.33f + frac * (if (isBackLayer) 0.20f else 0.12f)) + sway2
            val endY = fy0 + faceSize * (0.94f + (i % 3) * 0.02f)

            val hairPath = Path().apply {
                moveTo(startX, crownY + faceSize * (0.01f + frac * 0.02f))
                cubicTo(
                    templeX,
                    fy0 + faceSize * (0.14f + frac * 0.04f),
                    midX,
                    fy0 + faceSize * (0.54f + (if (silkMode) 0.05f else 0f)),
                    endX,
                    endY
                )
            }

            val strandColor = if (i % 2 == 0) palette.headHairPrimary else palette.headHairSecondary
            val alpha = if (isBackLayer) (0.36f + frac * 0.18f) else (0.72f - frac * 0.25f)
            val width = if (isBackLayer) 2.1.dp.toPx() else 1.25.dp.toPx()

            drawPath(
                path = hairPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        strandColor.copy(alpha = alpha),
                        strandColor.copy(alpha = alpha * 0.85f),
                        Color.Transparent
                    ),
                    startY = crownY,
                    endY = endY
                ),
                style = Stroke(width = width, cap = StrokeCap.Round)
            )
        }
    }
}

/**
 * Model 7: Aero Glow — Dramatic Long Wind-Blown Iridescent Flowing Hair Sweeping to the Right
 * with Multi-Layered Sine-Wave Bézier Physics (increases billow motion while speaking).
 */
private fun DrawScope.drawAeroWindBlownHair(
    fx0: Float,
    fy0: Float,
    faceSize: Float,
    canvasWidth: Float,
    flowPhase: Float,
    speechEnergy: Float,
    palette: JarvisThemePalette,
    isBackLayer: Boolean
) {
    val cx = fx0 + faceSize * 0.50f
    val crownY = fy0 + faceSize * 0.065f
    val windAmp = 1f + speechEnergy * 0.85f
    val rightReachMax = min(canvasWidth * 0.48f, faceSize * 0.92f)

    // Left gentle wind-lifted framing strands
    val leftStrands = if (isBackLayer) 4 else 3
    for (i in 0 until leftStrands) {
        val f = i / leftStrands.toFloat()
        val sway = sin(flowPhase + i * 0.8f).toFloat() * faceSize * 0.028f * windAmp
        val path = Path().apply {
            moveTo(cx - faceSize * 0.02f, crownY + f * faceSize * 0.02f)
            cubicTo(
                cx - faceSize * (0.28f + f * 0.09f),
                fy0 + faceSize * 0.22f,
                cx - faceSize * (0.27f + f * 0.08f) + sway,
                fy0 + faceSize * 0.62f,
                cx - faceSize * (0.24f + f * 0.12f) + sway * 1.4f,
                fy0 + faceSize * 0.96f
            )
        }
        val color = if (i % 2 == 0) palette.headHairPrimary else palette.headHairSecondary
        drawPath(
            path = path,
            brush = Brush.verticalGradient(
                colors = listOf(color.copy(alpha = if (isBackLayer) 0.42f else 0.78f), Color.Transparent),
                startY = crownY,
                endY = fy0 + faceSize * 0.98f
            ),
            style = Stroke(width = if (isBackLayer) 2.2.dp.toPx() else 1.25.dp.toPx(), cap = StrokeCap.Round)
        )
    }

    // Signature Dramatic Wind-Blown Rightward Flying Hair Ribbons (matching Aero Glow reference!)
    val rightStrands = if (isBackLayer) 11 else 8
    for (i in 0 until rightStrands) {
        val f = i / (rightStrands - 1).coerceAtLeast(1).toFloat()
        val wave1 = sin(flowPhase * 1.25f + i * 0.55f).toFloat() * faceSize * 0.048f * windAmp
        val wave2 = cos(flowPhase * 1.45f - i * 0.72f).toFloat() * faceSize * 0.062f * windAmp

        val startX = cx + faceSize * (-0.04f + f * 0.18f)
        val startY = crownY + faceSize * (0.01f + f * 0.16f)

        val cp1X = cx + faceSize * (0.34f + f * 0.16f)
        val cp1Y = fy0 + faceSize * (0.14f + f * 0.34f) + wave1 * 0.6f

        val cp2X = cx + rightReachMax * (0.64f + f * 0.16f)
        val cp2Y = fy0 + faceSize * (0.34f + f * 0.36f) - wave1 + wave2 * 0.5f

        val endX = cx + rightReachMax * (0.86f + (i % 3) * 0.07f)
        val endY = fy0 + faceSize * (0.28f + f * 0.58f) + wave2

        val ribbon = Path().apply {
            moveTo(startX, startY)
            cubicTo(cp1X, cp1Y, cp2X, cp2Y, endX, endY)
        }

        val cStart = lerp(palette.headHairPrimary, Color.White, 0.25f)
        val cMid = if (i % 2 == 0) Color(0xFFFF86D6) else Color(0xFF42B8FF)
        val alpha = if (isBackLayer) 0.44f else 0.84f

        drawPath(
            path = ribbon,
            brush = Brush.horizontalGradient(
                colors = listOf(
                    cStart.copy(alpha = alpha),
                    cMid.copy(alpha = alpha * 0.92f),
                    palette.headHairSecondary.copy(alpha = alpha * 0.65f),
                    Color.Transparent
                ),
                startX = startX,
                endX = endX
            ),
            style = Stroke(
                width = (if (isBackLayer) 2.8.dp else 1.35.dp).toPx(),
                cap = StrokeCap.Round
            )
        )
    }
}

/**
 * Orbiting glossy iridescent bubbles around Aero Glow's face and wind-blown hair.
 */
private fun DrawScope.drawAeroFaceBubbles(
    fx0: Float,
    fy0: Float,
    faceSize: Float,
    canvasWidth: Float,
    flowPhase: Float,
    speechEnergy: Float
) {
    val cx = fx0 + faceSize * 0.50f
    val specs = listOf(
        Triple(-0.42f, 0.22f, 4.2f),
        Triple(-0.36f, 0.58f, 2.8f),
        Triple(-0.48f, 0.78f, 3.6f),
        Triple(0.42f, 0.18f, 4.8f),
        Triple(0.56f, 0.34f, 3.4f),
        Triple(0.68f, 0.52f, 5.2f),
        Triple(0.48f, 0.74f, 3.0f),
        Triple(0.76f, 0.70f, 3.8f),
        Triple(0.62f, 0.86f, 2.6f)
    )
    specs.forEachIndexed { idx, (nx, ny, rDp) ->
        val driftX = cos(flowPhase + idx * 0.9f).toFloat() * faceSize * 0.025f * (1f + speechEnergy * 0.5f)
        val driftY = sin(flowPhase * 1.1f + idx * 1.2f).toFloat() * faceSize * 0.032f
        val padPx = 8.dp.toPx()
        val maxX = (canvasWidth - padPx).coerceAtLeast(padPx)
        val bx = (cx + nx * faceSize + driftX).coerceIn(padPx, maxX)
        val by = fy0 + ny * faceSize + driftY
        val br = rDp.dp.toPx()
        val tint = if (idx % 2 == 0) Color(0xFF72D2FF) else Color(0xFFFF9CE8)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = 0.12f), tint.copy(alpha = 0.32f), tint.copy(alpha = 0.68f)),
                center = Offset(bx, by),
                radius = br
            ),
            radius = br,
            center = Offset(bx, by)
        )
        drawCircle(color = Color.White.copy(alpha = 0.75f), radius = br, center = Offset(bx, by), style = Stroke(width = 0.75.dp.toPx()))
        drawCircle(color = Color.White.copy(alpha = 0.95f), radius = br * 0.28f, center = Offset(bx - br * 0.3f, by - br * 0.3f))
    }
}
