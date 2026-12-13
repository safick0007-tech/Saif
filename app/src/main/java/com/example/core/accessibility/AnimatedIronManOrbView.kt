package com.example.core.accessibility

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * High-craft 60fps Animated Mark-LVII Iron Man Floating Orb View.
 *
 * Features designed specifically for Mark-LVII's medium-sized floating overlay:
 * - Sculpted Crimson-Red & Titanium-Gold metallic Iron Man helmet with specular armor highlights.
 * - Rotating outer Arc-Reactor hologram energy ring (Cyan in Standby, Emerald-Cyan when Listening,
 *   Radiant Gold-Plasma when Speaking/Executing).
 * - Animated Glowing Blinking & Flickering LED Eyes ("চোখ দিয়ে লাইটিং আলো মিটমিট করবে"):
 *   smooth natural eye-blinks in standby, and bright twinkling plasma flickers + light flares
 *   synced in real time to live voice/speech amplitude whenever listening or speaking.
 * - Articulated Moving Jaw, Mouth & Illuminated Lip-Sync Grille ("মুখ আর ঠোঁট নড়াচড়া করবে"):
 *   metallic upper/lower jaw & glowing lip plates visibly open, articulate, and pulse smoothly
 *   in live sync with user speech and JARVIS speech.
 */
class AnimatedIronManOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var animMode: IronManOrbAnimMode = IronManOrbAnimMode.IDLE
    private var targetVoiceLevel: Float = 0f
    private var smoothVoiceLevel: Float = 0f
    private var animTimeSec: Float = 0f
    private var lastFrameNanos: Long = 0L
    private var isRunningAnim: Boolean = false

    // Cached reusable paints & geometry to keep 60fps GC-free
    private val bgDiscPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val auraRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val crimsonArmorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val goldPlatePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val goldShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val seamLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(210, 42, 12, 10)
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val eyeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val eyeCorePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mouthInteriorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lipGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flarePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val helmetPath = Path()
    private val facePlatePath = Path()
    private val browCrestPath = Path()
    private val leftEyePath = Path()
    private val rightEyePath = Path()
    private val upperLipPath = Path()
    private val lowerJawPath = Path()
    private val mouthAperturePath = Path()
    private val arcRect = RectF()
    private val innerArcRect = RectF()

    private var cachedWidth = 0
    private var cachedHeight = 0

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isRunningAnim || !isAttachedToWindow) return
            val dt = if (lastFrameNanos == 0L) {
                0.016f
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
            }
            lastFrameNanos = frameTimeNanos
            animTimeSec += dt

            // Smoothly interpolate voice level + synthesize lively cadence during active listening/speaking
            val dynamicTarget = when (animMode) {
                IronManOrbAnimMode.SPEAKING -> {
                    val base = targetVoiceLevel.coerceIn(0f, 1f)
                    val syllableWave = (0.35f + 0.35f * sin(animTimeSec * 16.5f) + 0.22f * sin(animTimeSec * 25.3f)).coerceIn(0.12f, 0.95f)
                    maxOf(base, syllableWave * 0.78f)
                }
                IronManOrbAnimMode.LISTENING -> {
                    val base = targetVoiceLevel.coerceIn(0f, 1f)
                    val microPulse = (0.14f + 0.14f * sin(animTimeSec * 9.5f)).coerceIn(0.06f, 0.30f)
                    maxOf(base, microPulse)
                }
                IronManOrbAnimMode.THINKING -> {
                    (0.28f + 0.22f * sin(animTimeSec * 8.0f)).coerceIn(0.10f, 0.55f)
                }
                IronManOrbAnimMode.IDLE -> 0f
            }
            val lerpRate = if (dynamicTarget > smoothVoiceLevel) 0.42f else 0.22f
            smoothVoiceLevel += (dynamicTarget - smoothVoiceLevel) * lerpRate

            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        isClickable = true
        isFocusable = false
    }

    fun setOrbAnimationState(mode: IronManOrbAnimMode, voiceLevel: Float = targetVoiceLevel) {
        animMode = mode
        targetVoiceLevel = voiceLevel.coerceIn(0f, 1f)
        if (!isRunningAnim && isAttachedToWindow) {
            startAnimLoop()
        }
        postInvalidateOnAnimation()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnimLoop()
    }

    override fun onDetachedFromWindow() {
        stopAnimLoop()
        super.onDetachedFromWindow()
    }

    private fun startAnimLoop() {
        if (isRunningAnim) return
        isRunningAnim = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopAnimLoop() {
        isRunningAnim = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun ensureShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || (w == cachedWidth && h == cachedHeight)) return
        cachedWidth = w
        cachedHeight = h
        val cx = w * 0.5f
        val cy = h * 0.5f
        val r = minOf(w, h) * 0.48f

        bgDiscPaint.shader = RadialGradient(
            cx, cy, r,
            intArrayOf(
                Color.parseColor("#FA0D1F34"),
                Color.parseColor("#F4071222"),
                Color.parseColor("#EE030812")
            ),
            floatArrayOf(0f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )

        crimsonArmorPaint.shader = LinearGradient(
            cx - r * 0.55f, cy - r * 0.75f,
            cx + r * 0.55f, cy + r * 0.75f,
            intArrayOf(
                Color.parseColor("#D8232A"),
                Color.parseColor("#9C0D14"),
                Color.parseColor("#65050B"),
                Color.parseColor("#B81922")
            ),
            floatArrayOf(0f, 0.38f, 0.74f, 1f),
            Shader.TileMode.CLAMP
        )

        goldPlatePaint.shader = LinearGradient(
            cx - r * 0.45f, cy - r * 0.65f,
            cx + r * 0.45f, cy + r * 0.65f,
            intArrayOf(
                Color.parseColor("#FFF0A6"),
                Color.parseColor("#F5BD38"),
                Color.parseColor("#C78316"),
                Color.parseColor("#F7CF63")
            ),
            floatArrayOf(0f, 0.34f, 0.74f, 1f),
            Shader.TileMode.CLAMP
        )

        goldShadowPaint.shader = LinearGradient(
            cx, cy + r * 0.12f,
            cx, cy + r * 0.72f,
            intArrayOf(
                Color.parseColor("#E3A328"),
                Color.parseColor("#A6670C")
            ),
            null,
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        ensureShaders(w, h)

        val cx = w * 0.5f
        val cy = h * 0.5f
        val radius = minOf(w, h) * 0.47f
        val unit = radius // 1.0 * unit = outer disc radius

        val accentColor = when (animMode) {
            IronManOrbAnimMode.LISTENING -> Color.parseColor("#00FFCC")
            IronManOrbAnimMode.SPEAKING -> Color.parseColor("#FFD54F")
            IronManOrbAnimMode.THINKING -> Color.parseColor("#38BDF8")
            IronManOrbAnimMode.IDLE -> Color.parseColor("#00E5FF")
        }
        val secondaryColor = when (animMode) {
            IronManOrbAnimMode.LISTENING -> Color.parseColor("#00E5FF")
            IronManOrbAnimMode.SPEAKING -> Color.parseColor("#00E5FF")
            IronManOrbAnimMode.THINKING -> Color.parseColor("#FFD54F")
            IronManOrbAnimMode.IDLE -> Color.parseColor("#FFD166")
        }

        // 1. Subtle breathing scale pulse when active
        val breatheScale = when (animMode) {
            IronManOrbAnimMode.LISTENING -> 1f + 0.025f * sin(animTimeSec * 7.2f) + smoothVoiceLevel * 0.03f
            IronManOrbAnimMode.SPEAKING -> 1f + 0.02f * sin(animTimeSec * 10.5f) + smoothVoiceLevel * 0.028f
            IronManOrbAnimMode.THINKING -> 1f + 0.018f * sin(animTimeSec * 5.0f)
            IronManOrbAnimMode.IDLE -> 1f + 0.01f * sin(animTimeSec * 2.1f)
        }

        canvas.save()
        canvas.scale(breatheScale, breatheScale, cx, cy)

        // 2. Dark Stark Holographic Disc Backdrop + Outer Glow Halo
        val haloAlpha = (70 + (smoothVoiceLevel * 125).toInt() + (22 * sin(animTimeSec * 4.5f)).toInt()).coerceIn(45, 220)
        auraRingPaint.color = Color.argb(haloAlpha, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        auraRingPaint.strokeWidth = unit * 0.085f
        canvas.drawCircle(cx, cy, unit * 0.96f, auraRingPaint)

        canvas.drawCircle(cx, cy, unit * 0.92f, bgDiscPaint)

        // 3. Rotating Arc-Reactor HUD Ring Segments
        val spinSpeed = when (animMode) {
            IronManOrbAnimMode.LISTENING -> 95f
            IronManOrbAnimMode.SPEAKING -> 130f
            IronManOrbAnimMode.THINKING -> 165f
            IronManOrbAnimMode.IDLE -> 28f
        }
        val rotDeg = (animTimeSec * spinSpeed) % 360f
        arcRect.set(cx - unit * 0.90f, cy - unit * 0.90f, cx + unit * 0.90f, cy + unit * 0.90f)
        auraRingPaint.strokeWidth = unit * 0.052f
        auraRingPaint.color = accentColor
        for (i in 0 until 4) {
            val start = rotDeg + i * 90f
            canvas.drawArc(arcRect, start, 52f, false, auraRingPaint)
        }
        innerArcRect.set(cx - unit * 0.81f, cy - unit * 0.81f, cx + unit * 0.81f, cy + unit * 0.81f)
        auraRingPaint.strokeWidth = unit * 0.026f
        auraRingPaint.color = Color.argb(170, Color.red(secondaryColor), Color.green(secondaryColor), Color.blue(secondaryColor))
        for (i in 0 until 3) {
            val start = -rotDeg * 1.35f + i * 120f
            canvas.drawArc(innerArcRect, start, 64f, false, auraRingPaint)
        }

        // ---- IRON MAN MARK-LVII HELMET GEOMETRY ----
        val headW = unit * 0.56f
        val headTop = cy - unit * 0.66f
        val jawDropPx = when (animMode) {
            IronManOrbAnimMode.SPEAKING -> smoothVoiceLevel * unit * 0.145f
            IronManOrbAnimMode.LISTENING -> smoothVoiceLevel * unit * 0.115f
            IronManOrbAnimMode.THINKING -> smoothVoiceLevel * unit * 0.045f
            IronManOrbAnimMode.IDLE -> (0.008f + 0.008f * sin(animTimeSec * 2.4f)) * unit
        }

        // 4. Outer Crimson Armor Shell (Helmet Crown, Temples, Cheeks)
        helmetPath.reset()
        helmetPath.moveTo(cx, headTop)
        helmetPath.cubicTo(
            cx + headW * 0.72f, headTop,
            cx + headW * 1.06f, cy - unit * 0.34f,
            cx + headW * 0.98f, cy + unit * 0.08f
        )
        helmetPath.lineTo(cx + headW * 0.82f, cy + unit * 0.42f + jawDropPx * 0.35f)
        helmetPath.lineTo(cx + headW * 0.42f, cy + unit * 0.67f + jawDropPx * 0.7f)
        helmetPath.lineTo(cx - headW * 0.42f, cy + unit * 0.67f + jawDropPx * 0.7f)
        helmetPath.lineTo(cx - headW * 0.82f, cy + unit * 0.42f + jawDropPx * 0.35f)
        helmetPath.lineTo(cx - headW * 0.98f, cy + unit * 0.08f)
        helmetPath.cubicTo(
            cx - headW * 1.06f, cy - unit * 0.34f,
            cx - headW * 0.72f, headTop,
            cx, headTop
        )
        helmetPath.close()
        canvas.drawPath(helmetPath, crimsonArmorPaint)

        // Helmet dark outline bevel
        seamLinePaint.strokeWidth = unit * 0.032f
        canvas.drawPath(helmetPath, seamLinePaint)

        // 5. Sculpted Titanium-Gold Faceplate (Upper Mask: Forehead, Cheekbones, Upper Lip)
        facePlatePath.reset()
        facePlatePath.moveTo(cx - headW * 0.34f, cy - unit * 0.52f)
        facePlatePath.lineTo(cx - headW * 0.18f, cy - unit * 0.34f)
        facePlatePath.lineTo(cx + headW * 0.18f, cy - unit * 0.34f)
        facePlatePath.lineTo(cx + headW * 0.34f, cy - unit * 0.52f)
        facePlatePath.lineTo(cx + headW * 0.74f, cy - unit * 0.36f)
        facePlatePath.lineTo(cx + headW * 0.80f, cy - unit * 0.02f)
        facePlatePath.lineTo(cx + headW * 0.64f, cy + unit * 0.30f)
        // Upper lip contour
        facePlatePath.lineTo(cx + headW * 0.36f, cy + unit * 0.28f)
        facePlatePath.lineTo(cx, cy + unit * 0.33f)
        facePlatePath.lineTo(cx - headW * 0.36f, cy + unit * 0.28f)
        facePlatePath.lineTo(cx - headW * 0.64f, cy + unit * 0.30f)
        facePlatePath.lineTo(cx - headW * 0.80f, cy - unit * 0.02f)
        facePlatePath.lineTo(cx - headW * 0.74f, cy - unit * 0.36f)
        facePlatePath.close()
        canvas.drawPath(facePlatePath, goldPlatePaint)
        seamLinePaint.strokeWidth = unit * 0.024f
        canvas.drawPath(facePlatePath, seamLinePaint)

        // Center Crimson Forehead Fin / Crest Accent
        browCrestPath.reset()
        browCrestPath.moveTo(cx - headW * 0.24f, cy - unit * 0.63f)
        browCrestPath.lineTo(cx + headW * 0.24f, cy - unit * 0.63f)
        browCrestPath.lineTo(cx + headW * 0.16f, cy - unit * 0.34f)
        browCrestPath.lineTo(cx - headW * 0.16f, cy - unit * 0.34f)
        browCrestPath.close()
        canvas.drawPath(browCrestPath, crimsonArmorPaint)
        canvas.drawPath(browCrestPath, seamLinePaint)

        // Metallic specular sheen on forehead & cheeks
        highlightPaint.color = Color.argb(145, 255, 252, 224)
        highlightPaint.strokeWidth = unit * 0.022f
        canvas.drawLine(
            cx - headW * 0.56f, cy - unit * 0.34f,
            cx - headW * 0.34f, cy - unit * 0.44f,
            highlightPaint
        )
        canvas.drawLine(
            cx + headW * 0.34f, cy - unit * 0.44f,
            cx + headW * 0.56f, cy - unit * 0.34f,
            highlightPaint
        )

        // Sculpted cheek contour lines
        seamLinePaint.strokeWidth = unit * 0.018f
        canvas.drawLine(cx - headW * 0.74f, cy + unit * 0.04f, cx - headW * 0.40f, cy + unit * 0.20f, seamLinePaint)
        canvas.drawLine(cx + headW * 0.74f, cy + unit * 0.04f, cx + headW * 0.40f, cy + unit * 0.20f, seamLinePaint)

        // 6. ARTICULATED MOVING MOUTH, LIPS & LOWER JAW ("আয়রন ম্যানের মুখ আর ঠোঁট নড়াচড়া করবে")
        val mouthCenterY = cy + unit * 0.37f + jawDropPx * 0.35f
        val mouthOpenHalfH = unit * 0.028f + jawDropPx * 0.62f
        val mouthHalfW = headW * (0.44f + smoothVoiceLevel * 0.12f)

        // Dark glowing mouth interior cavity when lips part
        mouthAperturePath.reset()
        mouthAperturePath.moveTo(cx - mouthHalfW, mouthCenterY - mouthOpenHalfH * 0.25f)
        mouthAperturePath.lineTo(cx - mouthHalfW * 0.45f, mouthCenterY - mouthOpenHalfH)
        mouthAperturePath.lineTo(cx + mouthHalfW * 0.45f, mouthCenterY - mouthOpenHalfH)
        mouthAperturePath.lineTo(cx + mouthHalfW, mouthCenterY - mouthOpenHalfH * 0.25f)
        mouthAperturePath.lineTo(cx + mouthHalfW * 0.65f, mouthCenterY + mouthOpenHalfH)
        mouthAperturePath.lineTo(cx - mouthHalfW * 0.65f, mouthCenterY + mouthOpenHalfH)
        mouthAperturePath.close()

        mouthInteriorPaint.color = Color.parseColor("#0A1320")
        canvas.drawPath(mouthAperturePath, mouthInteriorPaint)

        // Glowing Plasma Voice Lip-Sync Bars inside the parting mouth
        val lipGlowIntensity = when (animMode) {
            IronManOrbAnimMode.SPEAKING -> (0.55f + smoothVoiceLevel * 0.45f).coerceIn(0.45f, 1f)
            IronManOrbAnimMode.LISTENING -> (0.45f + smoothVoiceLevel * 0.55f).coerceIn(0.35f, 1f)
            IronManOrbAnimMode.THINKING -> 0.52f
            IronManOrbAnimMode.IDLE -> (0.24f + 0.14f * sin(animTimeSec * 2.8f)).coerceIn(0.15f, 0.42f)
        }
        val lipColor = if (animMode == IronManOrbAnimMode.SPEAKING) {
            Color.parseColor("#FFE57F")
        } else {
            Color.parseColor("#67F8FF")
        }
        lipGlowPaint.color = Color.argb(
            (lipGlowIntensity * 255).toInt().coerceIn(50, 255),
            Color.red(lipColor),
            Color.green(lipColor),
            Color.blue(lipColor)
        )
        lipGlowPaint.strokeWidth = unit * 0.026f
        lipGlowPaint.style = Paint.Style.FILL

        // Animated glowing inner voice grille bars that dance with speech
        val barCount = 5
        val barAreaW = mouthHalfW * 1.32f
        val barStep = barAreaW / barCount
        for (i in 0 until barCount) {
            val normDistFromCenter = abs(i - 2) / 2.2f
            val wave = abs(sin(animTimeSec * (11f + i * 2.3f) + i * 0.9f))
            val barH = (mouthOpenHalfH * (0.45f + 0.72f * (1f - normDistFromCenter) * (0.4f + 0.6f * wave)))
                .coerceAtLeast(unit * 0.018f)
            val bx = cx - barAreaW * 0.5f + barStep * (i + 0.5f)
            canvas.drawRoundRect(
                bx - barStep * 0.28f,
                mouthCenterY - barH * 0.68f,
                bx + barStep * 0.28f,
                mouthCenterY + barH * 0.68f,
                unit * 0.015f,
                unit * 0.015f,
                lipGlowPaint
            )
        }

        // Sculpted Upper Lip Plate (subtle upward lift when pronouncing wide vowels)
        val upperLipLift = jawDropPx * 0.24f
        upperLipPath.reset()
        upperLipPath.moveTo(cx - headW * 0.48f, cy + unit * 0.30f - upperLipLift * 0.4f)
        upperLipPath.lineTo(cx - headW * 0.20f, cy + unit * 0.27f - upperLipLift)
        upperLipPath.lineTo(cx, cy + unit * 0.30f - upperLipLift * 0.6f)
        upperLipPath.lineTo(cx + headW * 0.20f, cy + unit * 0.27f - upperLipLift)
        upperLipPath.lineTo(cx + headW * 0.48f, cy + unit * 0.30f - upperLipLift * 0.4f)
        upperLipPath.lineTo(cx + headW * 0.38f, cy + unit * 0.35f - upperLipLift * 0.5f)
        upperLipPath.lineTo(cx - headW * 0.38f, cy + unit * 0.35f - upperLipLift * 0.5f)
        upperLipPath.close()
        canvas.drawPath(upperLipPath, goldPlatePaint)
        seamLinePaint.strokeWidth = unit * 0.020f
        canvas.drawPath(upperLipPath, seamLinePaint)

        // Articulated Lower Lip & Titanium Chin Jaw Plate (moves up & down dynamically with speech!)
        val lowerJawTopY = mouthCenterY + mouthOpenHalfH * 0.68f
        lowerJawPath.reset()
        lowerJawPath.moveTo(cx - headW * 0.50f, lowerJawTopY - unit * 0.02f)
        lowerJawPath.lineTo(cx - headW * 0.24f, lowerJawTopY + unit * 0.02f)
        lowerJawPath.lineTo(cx + headW * 0.24f, lowerJawTopY + unit * 0.02f)
        lowerJawPath.lineTo(cx + headW * 0.50f, lowerJawTopY - unit * 0.02f)
        lowerJawPath.lineTo(cx + headW * 0.38f, lowerJawTopY + unit * 0.22f)
        lowerJawPath.lineTo(cx, lowerJawTopY + unit * 0.27f)
        lowerJawPath.lineTo(cx - headW * 0.38f, lowerJawTopY + unit * 0.22f)
        lowerJawPath.close()
        canvas.drawPath(lowerJawPath, goldShadowPaint)
        canvas.drawPath(lowerJawPath, seamLinePaint)

        // Glowing highlight along lower lip edge
        highlightPaint.color = Color.argb(
            (110 + (lipGlowIntensity * 120).toInt()).coerceIn(90, 235),
            Color.red(lipColor),
            Color.green(lipColor),
            Color.blue(lipColor)
        )
        highlightPaint.strokeWidth = unit * 0.020f
        canvas.drawLine(
            cx - headW * 0.30f, lowerJawTopY + unit * 0.015f,
            cx + headW * 0.30f, lowerJawTopY + unit * 0.015f,
            highlightPaint
        )

        // 7. ANIMATED GLOWING BLINKING & FLICKERING IRON MAN EYES ("চোখ দিয়ে লাইটিং আলো মিটমিট করবে")
        // Natural periodic blink every ~3.8s in standby; rapid shimmering plasma twinkle when talking/listening
        val blinkCycle = animTimeSec % 3.8f
        val blinkSquint = if (animMode == IronManOrbAnimMode.IDLE && blinkCycle > 3.60f) {
            val phase = ((blinkCycle - 3.60f) / 0.20f).coerceIn(0f, 1f)
            // 1 -> 0.14 -> 1 smooth realistic eye blink
            1f - 0.86f * sin(phase * PI.toFloat())
        } else {
            1f
        }

        // High-energy eye twinkle / flicker factor ("মিটমিট করে জ্বলবে")
        val eyeFlicker = when (animMode) {
            IronManOrbAnimMode.LISTENING -> {
                val twinkle = 0.52f + 0.48f * abs(sin(animTimeSec * 14.5f + smoothVoiceLevel * 4.5f))
                (0.45f + 0.55f * twinkle * (0.55f + 0.45f * smoothVoiceLevel)).coerceIn(0.35f, 1f)
            }
            IronManOrbAnimMode.SPEAKING -> {
                val twinkle = 0.55f + 0.45f * abs(sin(animTimeSec * 18.0f + cos(animTimeSec * 7.2f)))
                (0.55f + 0.45f * twinkle * (0.60f + 0.40f * smoothVoiceLevel)).coerceIn(0.42f, 1f)
            }
            IronManOrbAnimMode.THINKING -> {
                (0.40f + 0.60f * abs(sin(animTimeSec * 9.5f))).coerceIn(0.30f, 1f)
            }
            IronManOrbAnimMode.IDLE -> {
                // Gentle mesmerizing standby twinkle + blink
                val gentlePulse = 0.72f + 0.28f * sin(animTimeSec * 3.1f)
                (gentlePulse * blinkSquint).coerceIn(0.18f, 1f)
            }
        }

        val eyeY = cy - unit * 0.08f
        val eyeHalfH = unit * 0.064f * blinkSquint.coerceAtLeast(0.22f)
        val eyeInnerX = headW * 0.16f
        val eyeOuterX = headW * 0.64f

        // Left eye slit (sharp iconic Mark-LVII trapezoidal glow)
        leftEyePath.reset()
        leftEyePath.moveTo(cx - eyeOuterX, eyeY - eyeHalfH * 1.05f)
        leftEyePath.lineTo(cx - eyeInnerX, eyeY - eyeHalfH * 0.42f)
        leftEyePath.lineTo(cx - eyeInnerX * 1.18f, eyeY + eyeHalfH * 0.82f)
        leftEyePath.lineTo(cx - eyeOuterX * 0.90f, eyeY + eyeHalfH * 0.62f)
        leftEyePath.close()

        // Right eye slit (mirrored)
        rightEyePath.reset()
        rightEyePath.moveTo(cx + eyeOuterX, eyeY - eyeHalfH * 1.05f)
        rightEyePath.lineTo(cx + eyeInnerX, eyeY - eyeHalfH * 0.42f)
        rightEyePath.lineTo(cx + eyeInnerX * 1.18f, eyeY + eyeHalfH * 0.82f)
        rightEyePath.lineTo(cx + eyeOuterX * 0.90f, eyeY + eyeHalfH * 0.62f)
        rightEyePath.close()

        // Multi-layer luminous LED eye aura + radiant flare
        val eyeAuraColor = when (animMode) {
            IronManOrbAnimMode.SPEAKING -> Color.parseColor("#80F7FF")
            IronManOrbAnimMode.LISTENING -> Color.parseColor("#00FFF0")
            else -> Color.parseColor("#22EEFF")
        }
        val leftEyeCx = cx - (eyeInnerX + eyeOuterX) * 0.5f
        val rightEyeCx = cx + (eyeInnerX + eyeOuterX) * 0.5f
        val glowR = unit * (0.24f + eyeFlicker * 0.14f)

        drawEyeLightBloom(canvas, leftEyeCx, eyeY, glowR, eyeAuraColor, eyeFlicker)
        drawEyeLightBloom(canvas, rightEyeCx, eyeY, glowR, eyeAuraColor, eyeFlicker)

        // Eye slit socket border
        seamLinePaint.strokeWidth = unit * 0.022f
        canvas.drawPath(leftEyePath, seamLinePaint)
        canvas.drawPath(rightEyePath, seamLinePaint)

        // Bright white-cyan LED eye cores
        eyeCorePaint.color = Color.argb(
            (185 + (eyeFlicker * 70).toInt()).coerceIn(130, 255),
            235,
            255,
            255
        )
        canvas.drawPath(leftEyePath, eyeCorePaint)
        canvas.drawPath(rightEyePath, eyeCorePaint)

        // Anamorphic horizontal light streaks flashing across eyes when talking/listening!
        if (eyeFlicker > 0.48f) {
            val flareAlpha = (((eyeFlicker - 0.42f) / 0.58f) * 200f).toInt().coerceIn(0, 215)
            flarePaint.shader = LinearGradient(
                cx - unit * 0.72f, eyeY,
                cx + unit * 0.72f, eyeY,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb(flareAlpha, Color.red(eyeAuraColor), Color.green(eyeAuraColor), Color.blue(eyeAuraColor)),
                    Color.argb((flareAlpha * 0.45f).toInt(), 255, 255, 255),
                    Color.argb(flareAlpha, Color.red(eyeAuraColor), Color.green(eyeAuraColor), Color.blue(eyeAuraColor)),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.28f, 0.5f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            flarePaint.strokeWidth = unit * (0.028f + smoothVoiceLevel * 0.026f)
            flarePaint.style = Paint.Style.STROKE
            canvas.drawLine(cx - unit * 0.70f, eyeY, cx + unit * 0.70f, eyeY, flarePaint)
        }

        canvas.restore()
    }

    private fun drawEyeLightBloom(
        canvas: Canvas,
        ex: Float,
        ey: Float,
        glowRadius: Float,
        auraColor: Int,
        flicker: Float
    ) {
        val alphaCore = (flicker * 215f).toInt().coerceIn(30, 225)
        val alphaMid = (flicker * 110f).toInt().coerceIn(15, 130)
        eyeGlowPaint.shader = RadialGradient(
            ex, ey, glowRadius,
            intArrayOf(
                Color.argb(alphaCore, 230, 255, 255),
                Color.argb(alphaMid, Color.red(auraColor), Color.green(auraColor), Color.blue(auraColor)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(ex, ey, glowRadius, eyeGlowPaint)
    }
}
