package com.example.ui.components

import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asAndroidColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import com.example.core.voice.VisemeShape
import com.example.ui.theme.JarvisThemeModel
import com.example.ui.theme.JarvisThemePalette
import com.example.viewmodel.ReactorState
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class HairWindStyle {
    NONE,
    SHORT_CROWN_WAVE,
    PARTED_LONG_SILK,
    WIND_BLOWN_SWEEP
}

internal data class FaceRigLandmarks(
    val faceCenterX: Float,
    val leftEyeX: Float,
    val rightEyeX: Float,
    val eyeY: Float,
    val eyeHalfW: Float,
    val eyeHalfH: Float,
    val noseY: Float,
    val noseHalfW: Float,
    val mouthY: Float,
    val mouthHalfW: Float,
    val chinHalfSpanX: Float,
    val hairStyle: HairWindStyle
)

internal fun landmarksForModel(model: JarvisThemeModel): FaceRigLandmarks = when (model) {
    JarvisThemeModel.CLASSIC_JARVIS -> FaceRigLandmarks(
        faceCenterX = 0.500f,
        leftEyeX = 0.378f,
        rightEyeX = 0.622f,
        eyeY = 0.422f,
        eyeHalfW = 0.068f,
        eyeHalfH = 0.025f,
        noseY = 0.562f,
        noseHalfW = 0.065f,
        mouthY = 0.682f,
        mouthHalfW = 0.095f,
        chinHalfSpanX = 0.24f,
        hairStyle = HairWindStyle.NONE
    )
    JarvisThemeModel.CRIMSON_ARMOR -> FaceRigLandmarks(
        faceCenterX = 0.500f,
        leftEyeX = 0.398f,
        rightEyeX = 0.602f,
        eyeY = 0.402f,
        eyeHalfW = 0.064f,
        eyeHalfH = 0.022f,
        noseY = 0.518f,
        noseHalfW = 0.058f,
        mouthY = 0.614f,
        mouthHalfW = 0.088f,
        chinHalfSpanX = 0.22f,
        hairStyle = HairWindStyle.SHORT_CROWN_WAVE
    )
    JarvisThemeModel.STEALTH_SHADOW -> FaceRigLandmarks(
        faceCenterX = 0.500f,
        leftEyeX = 0.368f,
        rightEyeX = 0.632f,
        eyeY = 0.495f,
        eyeHalfW = 0.078f,
        eyeHalfH = 0.028f,
        noseY = 0.648f,
        noseHalfW = 0.070f,
        mouthY = 0.776f,
        mouthHalfW = 0.110f,
        chinHalfSpanX = 0.25f,
        hairStyle = HairWindStyle.NONE
    )
    JarvisThemeModel.FRIDAY_ROSE -> FaceRigLandmarks(
        faceCenterX = 0.500f,
        leftEyeX = 0.362f,
        rightEyeX = 0.638f,
        eyeY = 0.502f,
        eyeHalfW = 0.068f,
        eyeHalfH = 0.025f,
        noseY = 0.652f,
        noseHalfW = 0.065f,
        mouthY = 0.772f,
        mouthHalfW = 0.106f,
        chinHalfSpanX = 0.23f,
        hairStyle = HairWindStyle.PARTED_LONG_SILK
    )
    JarvisThemeModel.NOVA_VIOLET -> FaceRigLandmarks(
        faceCenterX = 0.500f,
        leftEyeX = 0.370f,
        rightEyeX = 0.632f,
        eyeY = 0.520f,
        eyeHalfW = 0.072f,
        eyeHalfH = 0.026f,
        noseY = 0.668f,
        noseHalfW = 0.066f,
        mouthY = 0.794f,
        mouthHalfW = 0.098f,
        chinHalfSpanX = 0.24f,
        hairStyle = HairWindStyle.NONE
    )
    JarvisThemeModel.AURORA_PEARL -> FaceRigLandmarks(
        faceCenterX = 0.500f,
        leftEyeX = 0.365f,
        rightEyeX = 0.635f,
        eyeY = 0.515f,
        eyeHalfW = 0.070f,
        eyeHalfH = 0.026f,
        noseY = 0.664f,
        noseHalfW = 0.065f,
        mouthY = 0.798f,
        mouthHalfW = 0.105f,
        chinHalfSpanX = 0.23f,
        hairStyle = HairWindStyle.PARTED_LONG_SILK
    )
    JarvisThemeModel.AERO_GLOW -> FaceRigLandmarks(
        faceCenterX = 0.500f,
        leftEyeX = 0.432f,
        rightEyeX = 0.568f,
        eyeY = 0.505f,
        eyeHalfW = 0.036f,
        eyeHalfH = 0.025f,
        noseY = 0.642f,
        noseHalfW = 0.036f,
        mouthY = 0.762f,
        mouthHalfW = 0.056f,
        chinHalfSpanX = 0.132f,
        hairStyle = HairWindStyle.WIND_BLOWN_SWEEP
    )
}

// Reusable UI-thread scratch buffers for zero-allocation 28x28 GPU elastic mesh rendering
private const val MESH_COLS = 28
private const val MESH_ROWS = 28
private val meshScratchVerts = FloatArray((MESH_COLS + 1) * (MESH_ROWS + 1) * 2)
private val meshBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

private inline fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val denom = edge1 - edge0
    if (denom == 0f) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / denom).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private inline fun gaussian(d: Float, sigma: Float): Float {
    val ratio = d / sigma
    return exp(-(ratio * ratio).toDouble()).toFloat()
}

/**
 * Spotless, shadow-free, zero-crack GPU elastic mesh animator shared across ALL 7 Mark-LVII themes:
 * - Renders the entire human face + hair as ONE unbroken 28x28 triangle mesh via `drawBitmapMesh`
 *   with ZERO scanlines, ZERO dark shadow overlays, ZERO stray waveform streaks, and ZERO seams.
 * - Full-face natural speech articulation: lips, jaw, nose micro-flex, cheek smile lift, expressive
 *   eyebrows, and elastic eyelid blinks move together like a real living human speaking.
 * - Continuous wind-rippling hair physics across female flowing hair (and Crimson crown hair),
 *   gracefully intensifying as they speak.
 */
internal fun DrawScope.drawLivingAnimatedHumanFace(
    bitmap: ImageBitmap,
    model: JarvisThemeModel,
    palette: JarvisThemePalette,
    reactorState: ReactorState,
    smoothMouth: Float,
    visemeShape: VisemeShape,
    blinkProgress: Float,
    hologramPulse: Float,
    flowPhase: Float,
    @Suppress("UNUSED_PARAMETER") scanLineY: Float,
    stateTint: ColorFilter?
) {
    val lm = landmarksForModel(model)
    val imgAspect = bitmap.width.toFloat() / bitmap.height.toFloat().coerceAtLeast(1f)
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

    val dstX = (size.width - drawW) * 0.5f
    val dstY = (size.height - drawH).coerceAtLeast(0f)
    val faceCx = dstX + drawW * lm.faceCenterX

    // Viseme-driven lip, jaw, nose & cheek anatomy curves
    val visemeOpenFactor = when (visemeShape) {
        VisemeShape.AH -> 1.00f
        VisemeShape.WIDE -> 0.88f
        VisemeShape.OH -> 0.80f
        VisemeShape.EE -> 0.48f
        VisemeShape.CLOSED -> 0.14f
    }
    val visemeWidthFactor = when (visemeShape) {
        VisemeShape.OH -> 0.74f
        VisemeShape.EE -> 1.14f
        VisemeShape.WIDE -> 1.08f
        VisemeShape.AH -> 0.98f
        VisemeShape.CLOSED -> 0.94f
    }
    val jawOpenPx = if (smoothMouth > 0.015f) {
        drawH * 0.042f * smoothMouth * visemeOpenFactor
    } else {
        0f
    }
    val cornerHorizontalStretch = when (visemeShape) {
        VisemeShape.OH -> -0.16f * smoothMouth
        VisemeShape.EE -> 0.12f * smoothMouth
        VisemeShape.WIDE -> 0.08f * smoothMouth
        else -> 0.03f * smoothMouth
    }
    val cheekSmileLiftPx = when (visemeShape) {
        VisemeShape.EE -> drawH * 0.010f * smoothMouth
        VisemeShape.WIDE -> drawH * 0.008f * smoothMouth
        else -> drawH * 0.005f * smoothMouth
    }
    // Natural nostril micro-flare & nose tip expression while breathing and speaking
    val noseBreath = (0.35f + 0.65f * sin(flowPhase * 0.85f).coerceAtLeast(0f)) * 0.25f + smoothMouth * 0.75f
    val noseFlareScale = 0.055f * noseBreath
    val noseTipLiftPx = drawH * 0.0055f * smoothMouth

    // Expressive eyebrow lift synced to speech emphasis & attentive listening
    val speechBrowCadence = if (reactorState == ReactorState.SPEAKING) {
        (0.55f + 0.45f * sin(flowPhase * 1.65f)) * smoothMouth
    } else if (reactorState == ReactorState.LISTENING) {
        0.22f + 0.08f * sin(flowPhase * 0.7f)
    } else {
        0f
    }
    val browLiftPx = drawH * 0.013f * speechBrowCadence
    // Hair flows gracefully in the breeze at idle and ripples vividly while speaking
    val windBoost = 1.05f + smoothMouth * 0.85f

    // 1. Subtle back-layer luminous silk wisps behind female flowing hair
    if (lm.hairStyle == HairWindStyle.PARTED_LONG_SILK || lm.hairStyle == HairWindStyle.WIND_BLOWN_SWEEP) {
        drawFloatingWindHairStrands(
            dstX = dstX,
            dstY = dstY,
            drawW = drawW,
            drawH = drawH,
            lm = lm,
            palette = palette,
            flowPhase = flowPhase,
            speechEnergy = smoothMouth,
            isBackLayer = true
        )
    }

    // 2. Build continuous 28x28 elastic vertex mesh (ZERO seams, ZERO shadows, ZERO cracks!)
    val faceMidY = (lm.eyeY + lm.mouthY) * 0.49f
    val faceSafeRx = lm.chinHalfSpanX * 0.94f
    val faceSafeRy = 0.34f
    val mouthXSigma = lm.mouthHalfW * 1.24f
    val jawXSigma = lm.chinHalfSpanX * 0.88f
    val eyeXSigma = lm.eyeHalfW * 1.38f
    val browXSigma = lm.eyeHalfW * 1.55f
    val breathScale = 1f + sin(flowPhase * 0.55f) * 0.005f

    var vIdx = 0
    for (row in 0..MESH_ROWS) {
        val v = row.toFloat() / MESH_ROWS.toFloat()
        val bottomAnchor = 1f - smoothstep(0.91f, 1.00f, v) * 0.75f

        for (col in 0..MESH_COLS) {
            val u = col.toFloat() / MESH_COLS.toFloat()

            // Base coordinates with gentle organic living breath
            var vx = dstX + (lm.faceCenterX + (u - lm.faceCenterX) * breathScale) * drawW
            var vy = dstY + (faceMidY + (v - faceMidY) * breathScale) * drawH

            // --- A. Elastic Mouth, Lip, Jaw & Cheek Speech Articulation ---
            if (smoothMouth > 0.01f) {
                val dxM = u - lm.faceCenterX
                val dyM = v - lm.mouthY

                val lipX = gaussian(dxM, mouthXSigma)
                val jawX = gaussian(dxM, jawXSigma)

                // Lower lip & chin smoothly articulate downward (0 at upper lip, peaking on lower lip/chin)
                val lowerLipBand = smoothstep(-0.008f, 0.024f, dyM) *
                    gaussian(dyM - 0.032f, 0.125f) * bottomAnchor
                val lowerDrop = jawOpenPx * (0.68f * lipX + 0.32f * jawX) * lowerLipBand

                // Upper lip lifts smoothly on open vowels while staying seamlessly connected to philtrum
                val upperLipBand = smoothstep(0.008f, -0.022f, dyM) *
                    gaussian(dyM + 0.016f, 0.048f)
                val upperLift = jawOpenPx * 0.26f * lipX * upperLipBand

                // Natural horizontal corner rounding (OH) or warm smile stretch (EE / WIDE)
                val cornerBand = gaussian(dyM, 0.052f) * gaussian(dxM, lm.mouthHalfW * 1.55f)
                val cornerDx = dxM * drawW * cornerHorizontalStretch * cornerBand

                // Living cheek-bone lift in harmony with talking lips
                val cheekSide = gaussian(kotlin.math.abs(dxM) - lm.mouthHalfW * 1.28f, lm.mouthHalfW * 0.78f)
                val cheekBand = gaussian(dyM + 0.050f, 0.072f)
                val cheekLift = cheekSmileLiftPx * cheekSide * cheekBand

                vx += cornerDx
                vy += lowerDrop - upperLift - cheekLift
            }

            // --- B. Subtle Living Nose & Nostril Micro-Expression ("নাক ও মুখ একসাথে") ---
            if (noseBreath > 0.02f) {
                val dxN = u - lm.faceCenterX
                val dyN = v - lm.noseY
                val noseEnv = gaussian(dxN, lm.noseHalfW * 1.25f) * gaussian(dyN, 0.048f)
                if (noseEnv > 0.01f) {
                    vx += dxN * drawW * noseFlareScale * noseEnv
                    vy -= noseTipLiftPx * noseEnv
                }
            }

            // --- C. Elastic Eyelid Blink & Expressive Eyebrow Lift ---
            if (blinkProgress > 0.008f || browLiftPx > 0.05f) {
                val dyEye = v - lm.eyeY
                val dxL = u - lm.leftEyeX
                val dxR = u - lm.rightEyeX

                // Real pixel-continuous upper eyelid sweep downward during blinks
                if (blinkProgress > 0.008f) {
                    val eyeEnvX = gaussian(dxL, eyeXSigma) + gaussian(dxR, eyeXSigma)
                    if (eyeEnvX > 0.01f) {
                        val upperLidBand = gaussian(dyEye + lm.eyeHalfH * 0.55f, lm.eyeHalfH * 1.35f) *
                            smoothstep(lm.eyeHalfH * 0.75f, -lm.eyeHalfH * 0.15f, dyEye)
                        val lowerLidBand = gaussian(dyEye - lm.eyeHalfH * 0.65f, lm.eyeHalfH * 1.05f) *
                            smoothstep(-lm.eyeHalfH * 0.15f, lm.eyeHalfH * 0.55f, dyEye)
                        val lidClosePx = drawH * lm.eyeHalfH * 1.38f * blinkProgress * eyeEnvX
                        vy += lidClosePx * upperLidBand - lidClosePx * 0.28f * lowerLidBand
                    }
                }

                // Expressive human eyebrows gently lifting in sync with voice inflection
                if (browLiftPx > 0.05f) {
                    val browEnvX = gaussian(dxL, browXSigma) + gaussian(dxR, browXSigma)
                    if (browEnvX > 0.01f) {
                        val browBand = gaussian(dyEye + lm.eyeHalfH * 2.25f, lm.eyeHalfH * 1.45f)
                        vy -= browLiftPx * browEnvX * browBand
                    }
                }
            }

            // --- D. Seamless Continuous Wind-Blown Hair Physics (Zero Cracks, Zero Shadows!) ---
            when (lm.hairStyle) {
                HairWindStyle.PARTED_LONG_SILK -> {
                    val nxFace = (u - lm.faceCenterX) / faceSafeRx
                    val nyFace = (v - faceMidY) / faceSafeRy
                    val faceRadius = sqrt(nxFace * nxFace + nyFace * nyFace)
                    val outsideFace = smoothstep(0.86f, 1.24f, faceRadius)
                    val downHairWeight = smoothstep(0.05f, 0.30f, v)
                    val hairMask = outsideFace * downHairWeight

                    if (hairMask > 0.002f) {
                        val sidePhase = if (u < lm.faceCenterX) 0f else 0.95f
                        val wavePhase = flowPhase * 1.35f - v * 4.5f + sidePhase
                        val gust = sin(wavePhase) * 0.72f + sin(wavePhase * 1.85f + 0.6f) * 0.28f
                        val breezeX = drawW * 0.025f * windBoost * hairMask
                        val breezeY = drawH * 0.011f * windBoost * hairMask
                        vx += gust * breezeX
                        vy += cos(wavePhase * 0.92f) * breezeY
                    }
                }

                HairWindStyle.WIND_BLOWN_SWEEP -> {
                    // Right sweeping iridescent hair mane billowing fluidly like real silk in the wind
                    if (u > 0.56f) {
                        val rightMask = smoothstep(0.57f, 0.69f, u) *
                            smoothstep(0.03f, 0.18f, v) *
                            (1f - smoothstep(0.88f, 0.99f, v))
                        if (rightMask > 0.002f) {
                            val distOut = ((u - 0.57f) / 0.43f).coerceIn(0f, 1f)
                            val phase = flowPhase * 1.55f - distOut * 5.4f + v * 1.9f
                            val flutter = sin(phase) * 0.72f + sin(phase * 1.92f + 0.75f) * 0.28f
                            val tipScale = 0.30f + 0.70f * distOut
                            vy += flutter * drawH * 0.034f * windBoost * rightMask * tipScale
                            vx += cos(phase * 1.08f) * drawW * 0.013f * windBoost * rightMask * distOut
                        }
                    }
                    // Left cheek-framing glowing locks swaying softly in the breeze
                    if (u < 0.42f) {
                        val leftMask = smoothstep(0.41f, 0.30f, u) *
                            smoothstep(0.10f, 0.28f, v) *
                            (1f - smoothstep(0.88f, 0.99f, v))
                        if (leftMask > 0.002f) {
                            val phaseL = flowPhase * 1.30f - v * 4.0f
                            vx += sin(phaseL) * drawW * 0.014f * windBoost * leftMask
                            vy += cos(phaseL * 1.05f) * drawH * 0.009f * windBoost * leftMask
                        }
                    }
                }

                HairWindStyle.SHORT_CROWN_WAVE -> {
                    if (v < 0.29f) {
                        val crownMask = (1f - smoothstep(0.13f, 0.28f, v)) *
                            gaussian(u - lm.faceCenterX, 0.24f)
                        if (crownMask > 0.002f) {
                            val cPhase = flowPhase * 1.40f + u * 5.2f
                            vx += sin(cPhase) * drawW * 0.010f * windBoost * crownMask
                            vy += cos(cPhase * 1.15f) * drawH * 0.006f * windBoost * crownMask
                        }
                    }
                }

                HairWindStyle.NONE -> Unit
            }

            meshScratchVerts[vIdx++] = vx
            meshScratchVerts[vIdx++] = vy
        }
    }

    // Draw the unbroken continuous human face + hair mesh in ONE crisp GPU pass!
    meshBitmapPaint.alpha = (hologramPulse * 255f).roundToInt().coerceIn(0, 255)
    meshBitmapPaint.colorFilter = stateTint?.asAndroidColorFilter()
    drawContext.canvas.nativeCanvas.drawBitmapMesh(
        bitmap.asAndroidBitmap(),
        MESH_COLS,
        MESH_ROWS,
        meshScratchVerts,
        0,
        null,
        0,
        meshBitmapPaint
    )

    // 3. Clean Luminous Lip Specular Glint when Speaking (ZERO dark shadow stains!)
    if (smoothMouth > 0.06f) {
        drawCleanTalkingLipGlint(
            cx = faceCx,
            mouthCenterY = dstY + drawH * lm.mouthY + jawOpenPx * 0.24f,
            jawOpenPx = jawOpenPx,
            mouthHalfW = drawW * lm.mouthHalfW * visemeWidthFactor,
            smoothMouth = smoothMouth,
            visemeShape = visemeShape,
            palette = palette
        )
    }

    // 4. Sparkling Living Human Eyes (Eye-Contact Catchlight & Clean Luminous Blink Lash — ZERO dark spots!)
    drawLivingHumanEyes(
        dstX = dstX,
        dstY = dstY,
        drawW = drawW,
        drawH = drawH,
        lm = lm,
        blinkProgress = blinkProgress,
        smoothMouth = smoothMouth,
        flowPhase = flowPhase,
        reactorState = reactorState,
        palette = palette
    )

    // 5. Delicate Front-Layer Luminous Wind-Blown Silk Hair Wisps
    if (lm.hairStyle != HairWindStyle.NONE) {
        drawFloatingWindHairStrands(
            dstX = dstX,
            dstY = dstY,
            drawW = drawW,
            drawH = drawH,
            lm = lm,
            palette = palette,
            flowPhase = flowPhase,
            speechEnergy = smoothMouth,
            isBackLayer = false
        )
    }
}

/**
 * Pure luminous lip highlight & subtle teeth sparkle synced to speech — zero dark patches or shadow marks.
 */
private fun DrawScope.drawCleanTalkingLipGlint(
    cx: Float,
    mouthCenterY: Float,
    jawOpenPx: Float,
    mouthHalfW: Float,
    smoothMouth: Float,
    visemeShape: VisemeShape,
    palette: JarvisThemePalette
) {
    val openH = (jawOpenPx * 0.85f).coerceAtLeast(1.2.dp.toPx() * smoothMouth)
    val cornerPinch = if (visemeShape == VisemeShape.OH) 0.70f else 0.84f
    val halfW = (mouthHalfW * cornerPinch).coerceAtLeast(3.dp.toPx())
    val topY = mouthCenterY - openH * 0.34f

    // Subtle crisp upper-teeth gleam on open vowels
    if (smoothMouth > 0.25f && visemeShape != VisemeShape.CLOSED) {
        val teethW = halfW * 0.44f
        val teethY = topY + openH * 0.30f
        drawLine(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    Color.White.copy(alpha = (0.24f * smoothMouth).coerceIn(0f, 0.30f)),
                    Color.Transparent
                ),
                startX = cx - teethW,
                endX = cx + teethW
            ),
            start = Offset(cx - teethW, teethY),
            end = Offset(cx + teethW, teethY),
            strokeWidth = (0.95f + smoothMouth * 0.50f).dp.toPx(),
            cap = StrokeCap.Round
        )
    }

    // Whisper-clean lower lip luminous specular highlight
    val lipHighlightW = halfW * 0.68f
    val lowerLipY = topY + openH * 0.94f
    drawLine(
        brush = Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                palette.headWireBright.copy(alpha = (0.28f * smoothMouth).coerceIn(0f, 0.36f)),
                Color.Transparent
            ),
            startX = cx - lipHighlightW,
            endX = cx + lipHighlightW
        ),
        start = Offset(cx - lipHighlightW, lowerLipY),
        end = Offset(cx + lipHighlightW, lowerLipY),
        strokeWidth = 1.15.dp.toPx(),
        cap = StrokeCap.Round
    )
}

/**
 * Crystal-clear living eye contact catchlight & delicate luminous blink lash (ZERO dark shadow circles!).
 */
private fun DrawScope.drawLivingHumanEyes(
    dstX: Float,
    dstY: Float,
    drawW: Float,
    drawH: Float,
    lm: FaceRigLandmarks,
    blinkProgress: Float,
    smoothMouth: Float,
    flowPhase: Float,
    reactorState: ReactorState,
    palette: JarvisThemePalette
) {
    val leftEye = Offset(dstX + drawW * lm.leftEyeX, dstY + drawH * lm.eyeY)
    val rightEye = Offset(dstX + drawW * lm.rightEyeX, dstY + drawH * lm.eyeY)
    val eyeW = drawW * lm.eyeHalfW
    val eyeH = drawH * lm.eyeHalfH

    val gazeX = sin(flowPhase * 0.48f) * eyeW * 0.16f + sin(flowPhase * 1.12f) * eyeW * 0.05f
    val gazeY = cos(flowPhase * 0.36f) * eyeH * 0.14f - smoothMouth * eyeH * 0.10f
    val eyeGlowColor = when (reactorState) {
        ReactorState.THINKING -> palette.accentBright
        ReactorState.SPEAKING -> palette.primaryBright
        else -> palette.headWireBright
    }

    listOf(leftEye, rightEye).forEach { eye ->
        if (blinkProgress < 0.78f) {
            val openVisibility = (1f - blinkProgress * 1.25f).coerceIn(0f, 1f)
            val irisCenter = Offset(eye.x + gazeX, eye.y + gazeY)
            val speakingSpark = if (reactorState == ReactorState.SPEAKING) {
                0.34f + smoothMouth * 0.34f
            } else if (reactorState == ReactorState.LISTENING || reactorState == ReactorState.THINKING) {
                0.30f
            } else {
                0.18f
            }

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        eyeGlowColor.copy(alpha = (speakingSpark * openVisibility).coerceIn(0f, 0.64f)),
                        palette.primary.copy(alpha = (speakingSpark * 0.28f * openVisibility).coerceIn(0f, 0.24f)),
                        Color.Transparent
                    ),
                    center = irisCenter,
                    radius = eyeW * 0.54f
                ),
                radius = eyeW * 0.54f,
                center = irisCenter
            )

            // Crisp corneal sparkle dot for genuine human eye contact
            drawCircle(
                color = Color.White.copy(alpha = (0.78f * openVisibility).coerceIn(0f, 0.88f)),
                radius = (eyeW * 0.105f).coerceIn(0.9.dp.toPx(), 2.0.dp.toPx()),
                center = Offset(irisCenter.x + eyeW * 0.10f, irisCenter.y - eyeH * 0.16f)
            )
        }

        // Clean luminous eyelid lash arc during smooth elastic mesh blinks (no dark smudge!)
        if (blinkProgress > 0.12f) {
            val lidY = eye.y + eyeH * (1.15f * blinkProgress - 0.55f)
            val lashPath = Path().apply {
                moveTo(eye.x - eyeW * 0.88f, eye.y + eyeH * 0.05f * blinkProgress)
                cubicTo(
                    eye.x - eyeW * 0.36f, lidY + eyeH * 0.38f,
                    eye.x + eyeW * 0.36f, lidY + eyeH * 0.38f,
                    eye.x + eyeW * 0.88f, eye.y + eyeH * 0.05f * blinkProgress
                )
            }
            drawPath(
                path = lashPath,
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        palette.headWireBright.copy(alpha = (0.42f + blinkProgress * 0.42f).coerceIn(0f, 0.86f)),
                        Color.Transparent
                    ),
                    startX = eye.x - eyeW * 0.90f,
                    endX = eye.x + eyeW * 0.90f
                ),
                style = Stroke(width = 1.15.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }
}

private fun DrawScope.drawFloatingWindHairStrands(
    dstX: Float,
    dstY: Float,
    drawW: Float,
    drawH: Float,
    lm: FaceRigLandmarks,
    palette: JarvisThemePalette,
    flowPhase: Float,
    speechEnergy: Float,
    isBackLayer: Boolean
) {
    val windBoost = 1.05f + speechEnergy * 0.80f

    when (lm.hairStyle) {
        HairWindStyle.PARTED_LONG_SILK -> {
            val strandCount = 5
            for (side in listOf(-1f, 1f)) {
                for (i in 0 until strandCount) {
                    val t = i.toFloat() / strandCount.toFloat()
                    val anchorX = dstX + drawW * (0.50f + side * (0.17f + t * 0.17f))
                    val anchorY = dstY + drawH * (0.10f + t * 0.14f)
                    val sway1 = sin(flowPhase * 1.35f + i * 0.68f + side * 0.7f) * drawW * 0.025f * windBoost
                    val sway2 = sin(flowPhase * 1.85f + i * 0.92f + side) * drawW * 0.036f * windBoost
                    val endX = dstX + drawW * (0.50f + side * (0.37f + t * 0.13f)) + sway2
                    val endY = dstY + drawH * (0.76f + t * 0.19f)

                    val path = Path().apply {
                        moveTo(anchorX, anchorY)
                        cubicTo(
                            anchorX + side * drawW * 0.11f + sway1 * 0.6f,
                            dstY + drawH * (0.35f + t * 0.06f),
                            anchorX + side * drawW * 0.16f + sway1 * 1.05f,
                            dstY + drawH * (0.58f + t * 0.08f),
                            endX,
                            endY
                        )
                    }
                    val color = if (i % 2 == 0) palette.headHairPrimary else palette.headHairSecondary
                    val alpha = if (isBackLayer) 0.18f + 0.10f * (1f - t) else 0.26f + 0.14f * (1f - t)
                    drawPath(
                        path = path,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                color.copy(alpha = alpha),
                                palette.headWireBright.copy(alpha = alpha * 0.72f),
                                Color.Transparent
                            ),
                            startY = anchorY,
                            endY = endY
                        ),
                        style = Stroke(width = (if (isBackLayer) 1.35f else 1.0f).dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
        }

        HairWindStyle.WIND_BLOWN_SWEEP -> {
            val ribbonCount = if (isBackLayer) 5 else 6
            for (i in 0 until ribbonCount) {
                val t = i.toFloat() / ribbonCount.toFloat()
                val startX = dstX + drawW * (0.55f + t * 0.05f)
                val startY = dstY + drawH * (0.14f + t * 0.42f)
                val waveA = sin(flowPhase * 1.55f + i * 0.65f) * drawH * 0.042f * windBoost
                val waveB = cos(flowPhase * 1.65f + i * 0.85f) * drawH * 0.050f * windBoost
                val endX = dstX + drawW * (0.86f + (i % 3) * 0.05f)
                val endY = dstY + drawH * (0.24f + t * 0.46f) + waveB

                val path = Path().apply {
                    moveTo(startX, startY)
                    cubicTo(
                        dstX + drawW * 0.67f, startY + drawH * 0.05f + waveA,
                        dstX + drawW * 0.78f, endY - drawH * 0.05f - waveA * 0.75f,
                        endX, endY
                    )
                }
                val color = if (i % 2 == 0) palette.headHairPrimary else palette.headHairSecondary
                val alpha = if (isBackLayer) 0.22f else 0.34f
                drawPath(
                    path = path,
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            color.copy(alpha = alpha),
                            Color.White.copy(alpha = alpha * 0.55f),
                            Color.Transparent
                        ),
                        startX = startX,
                        endX = endX
                    ),
                    style = Stroke(width = (if (isBackLayer) 1.9f else 1.15f).dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        HairWindStyle.SHORT_CROWN_WAVE -> {
            if (!isBackLayer) {
                for (i in 0 until 4) {
                    val t = i / 4f
                    val sx = dstX + drawW * (0.33f + t * 0.08f)
                    val sy = dstY + drawH * (0.12f + t * 0.04f)
                    val lift = sin(flowPhase * 1.40f + i * 0.85f) * drawH * 0.012f * windBoost
                    val ex = dstX + drawW * (0.58f + t * 0.08f)
                    val ey = dstY + drawH * (0.10f + t * 0.05f) + lift
                    val path = Path().apply {
                        moveTo(sx, sy)
                        cubicTo(
                            (sx + ex) * 0.5f, sy - drawH * 0.036f + lift,
                            ex - drawW * 0.05f, ey - drawH * 0.015f,
                            ex, ey
                        )
                    }
                    drawPath(
                        path = path,
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                palette.accentBright.copy(alpha = 0.26f),
                                palette.primaryBright.copy(alpha = 0.20f),
                                Color.Transparent
                            ),
                            startX = sx,
                            endX = ex
                        ),
                        style = Stroke(width = 1.0.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
        }

        HairWindStyle.NONE -> Unit
    }
}
