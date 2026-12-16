package com.example.core.screencast

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Hardware-friendly animated Google Gemini Live glowing orb / pill.
 *
 * - Resting / Ready: crisp white-to-sky-blue spherical pearl glow.
 * - User Speaking (`voiceLevel` > 0.11f): vibrant swirling multi-color aurora gradient
 *   (Cyan, Blue, Violet, Coral, Amber, Mint) pulsing proportionally to voice energy.
 * - JARVIS Speaking: fluid cyan-cobalt breathing luminance wave.
 * - Muted / Shield: cool silver-slate or protective amber glow.
 */
class GeminiGlowingOrbView(
    context: Context,
    private val isPillShape: Boolean = false
) : View(context) {

    private var phaseDeg: Float = 0f
    private var voiceLevel: Float = 0f
    private var smoothedVoice: Float = 0f
    private var isMicMuted: Boolean = false
    private var isJarvisSpeaking: Boolean = false
    private var isExecuting: Boolean = false
    private var isSafetyShield: Boolean = false

    private val density = resources.displayMetrics.density
    private val clipPath = Path()
    private val shapeRect = RectF()
    private val shaderMatrix = Matrix()

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val auroraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        color = Color.argb(150, 255, 255, 255)
    }

    private val auroraColors = intArrayOf(
        Color.parseColor("#4285F4"), // Gemini Blue
        Color.parseColor("#00D4FF"), // Electric Cyan
        Color.parseColor("#34A853"), // Mint Green
        Color.parseColor("#FBBC05"), // Warm Gold
        Color.parseColor("#EA4335"), // Coral Red
        Color.parseColor("#A855F7"), // Violet
        Color.parseColor("#4285F4")  // Wrap seamlessly
    )

    private val animator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 2_400L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { anim ->
            phaseDeg = anim.animatedValue as Float
            val targetVoice = when {
                isMicMuted -> 0f
                voiceLevel > 0.11f -> voiceLevel.coerceIn(0f, 1f)
                else -> 0f
            }
            // Fast attack, smooth organic decay so color swirl trails speech naturally
            smoothedVoice = if (targetVoice > smoothedVoice) {
                smoothedVoice * 0.45f + targetVoice * 0.55f
            } else {
                smoothedVoice * 0.88f + targetVoice * 0.12f
            }
            invalidate()
        }
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun updateLiveVisualState(
        voice: Float,
        micMuted: Boolean,
        jarvisSpeaking: Boolean,
        executing: Boolean,
        safetyShield: Boolean
    ) {
        voiceLevel = voice
        isMicMuted = micMuted
        isJarvisSpeaking = jarvisSpeaking
        isExecuting = executing
        isSafetyShield = safetyShield
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val cy = h * 0.5f
        val pad = 5f * density
        val radRad = Math.toRadians(phaseDeg.toDouble())
        val wave = (0.5f + 0.5f * sin(radRad * 2.0)).toFloat()

        // Slight energetic expansion when listening/speaking
        val activePulse = when {
            isMicMuted -> 0f
            smoothedVoice > 0.08f -> smoothedVoice * 3.0f * density
            isJarvisSpeaking -> (0.8f + wave * 1.4f) * density
            else -> 0f
        }
        val inset = (pad - activePulse * 0.45f).coerceAtLeast(2.2f * density)

        shapeRect.set(inset, inset, w - inset, h - inset)
        val corner = minOf(shapeRect.width(), shapeRect.height()) * 0.5f

        // 1. Soft atmospheric outer halo
        val haloColorCenter = when {
            isSafetyShield -> Color.argb(120, 245, 158, 11)
            isMicMuted -> Color.argb(70, 148, 163, 184)
            smoothedVoice > 0.14f -> {
                val blendIdx = ((phaseDeg / 60f).toInt()) % 5
                when (blendIdx) {
                    0 -> Color.argb(165, 66, 133, 244)
                    1 -> Color.argb(165, 0, 212, 255)
                    2 -> Color.argb(160, 168, 85, 247)
                    3 -> Color.argb(155, 251, 188, 5)
                    else -> Color.argb(160, 52, 168, 83)
                }
            }
            isJarvisSpeaking -> Color.argb((125 + (wave * 55)).toInt(), 59, 130, 246)
            else -> Color.argb(115, 110, 168, 255)
        }
        val haloRadius = (maxOf(w, h) * 0.56f).coerceAtLeast(8f)
        haloPaint.shader = RadialGradient(
            cx,
            cy,
            haloRadius,
            intArrayOf(haloColorCenter, Color.TRANSPARENT),
            floatArrayOf(0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(
            shapeRect.left - 3f * density,
            shapeRect.top - 3f * density,
            shapeRect.right + 3f * density,
            shapeRect.bottom + 3f * density,
            corner + 3f * density,
            corner + 3f * density,
            haloPaint
        )

        // 2. Clip inner glowing surface
        clipPath.reset()
        clipPath.addRoundRect(shapeRect, corner, corner, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        // Base gradient: iconic Gemini pearl-white top fading into serene sky-cobalt blue
        val baseTopColor = when {
            isMicMuted -> Color.parseColor("#E8EDF4")
            isSafetyShield -> Color.parseColor("#FFF4D6")
            else -> Color.parseColor("#FFFFFF")
        }
        val baseMidColor = when {
            isMicMuted -> Color.parseColor("#CBD5E1")
            isSafetyShield -> Color.parseColor("#FDE68A")
            isJarvisSpeaking -> Color.parseColor("#B8DBFF")
            else -> Color.parseColor("#D8EAFF")
        }
        val baseBottomColor = when {
            isMicMuted -> Color.parseColor("#8A99AD")
            isSafetyShield -> Color.parseColor("#F59E0B")
            isJarvisSpeaking -> Color.parseColor("#3B82F6")
            else -> Color.parseColor("#5B9BFF")
        }

        basePaint.shader = LinearGradient(
            shapeRect.left,
            shapeRect.top,
            shapeRect.right * 0.7f,
            shapeRect.bottom,
            intArrayOf(baseTopColor, baseMidColor, baseBottomColor),
            floatArrayOf(0.05f, 0.56f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(shapeRect, basePaint)

        // 3. Swirling Multi-Color Living Voice Aurora when User Speaks (or subtle wave when JARVIS speaks)
        val colorEnergy = when {
            isMicMuted -> 0f
            smoothedVoice > 0.09f -> ((smoothedVoice - 0.06f) * 1.45f).coerceIn(0.28f, 1f)
            isExecuting -> 0.65f
            isJarvisSpeaking -> 0.25f + wave * 0.22f
            else -> 0f
        }

        if (colorEnergy > 0.02f) {
            val sweep = SweepGradient(cx, cy, auroraColors, null)
            shaderMatrix.reset()
            val rotSpeed = if (smoothedVoice > 0.14f) phaseDeg * 2.5f else phaseDeg
            shaderMatrix.setRotate(rotSpeed, cx, cy)
            sweep.setLocalMatrix(shaderMatrix)

            auroraPaint.shader = sweep
            auroraPaint.alpha = (colorEnergy * 235f).toInt().coerceIn(0, 235)
            canvas.drawRect(shapeRect, auroraPaint)

            // Soft white floating inner cloud so multi-color glow stays luminous and silky, never muddy
            val driftX = cx + (cos(radRad * 2.0) * shapeRect.width() * 0.12).toFloat()
            val driftY = cy + (sin(radRad * 2.0) * shapeRect.height() * 0.10).toFloat()
            highlightPaint.shader = RadialGradient(
                driftX,
                driftY,
                maxOf(shapeRect.width(), shapeRect.height()) * 0.55f,
                intArrayOf(Color.argb(195, 255, 255, 255), Color.argb(40, 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(shapeRect, highlightPaint)
        } else {
            // Soft top-left pearl gloss highlight (matches Screenshots 1, 2, 3!)
            highlightPaint.shader = RadialGradient(
                shapeRect.left + shapeRect.width() * 0.34f,
                shapeRect.top + shapeRect.height() * 0.24f,
                maxOf(shapeRect.width(), shapeRect.height()) * 0.62f,
                intArrayOf(Color.argb(230, 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(shapeRect, highlightPaint)
        }

        // Subtle pill waveform shimmer when pill shape is active and voice is detected
        if (isPillShape && (smoothedVoice > 0.12f || isJarvisSpeaking)) {
            val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(175, 255, 255, 255)
                strokeCap = Paint.Cap.ROUND
                strokeWidth = 2.6f * density
            }
            val barCount = 5
            val span = 26f * density
            val startX = cx - span * 0.5f
            val step = span / (barCount - 1)
            val amp = (if (smoothedVoice > 0.12f) smoothedVoice else 0.45f) * 10f * density
            for (b in 0 until barCount) {
                val bx = startX + b * step
                val localWave = sin((phaseDeg * PI / 180.0) * 3.0 + b * 1.1).toFloat()
                val halfH = (3.5f * density) + kotlin.math.abs(localWave) * amp
                canvas.drawLine(bx, cy - halfH, bx, cy + halfH, barPaint)
            }
        }

        canvas.restore()

        // 4. Crisp outer pearl glass rim
        canvas.drawRoundRect(shapeRect, corner, corner, rimPaint)
    }
}

/**
 * Crisp vector-drawn icon button for the floating Gemini Live controls (no emoji dependency).
 */
class GeminiOverlayGlyphView(
    context: Context,
    var glyphType: GlyphType
) : View(context) {

    enum class GlyphType {
        PLUS,
        SCREEN_SHARE,
        MIC_ON,
        MIC_OFF,
        CLOSE_X,
        CAPTIONS,
        SPEAKER_ON,
        SPEAKER_OFF
    }

    private val density = resources.displayMetrics.density
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2.0f * density
        color = Color.parseColor("#1D222B")
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#1D222B")
    }

    var tintColor: Int = Color.parseColor("#1D222B")
        set(value) {
            field = value
            strokePaint.color = value
            fillPaint.color = value
            invalidate()
        }

    fun setGlyph(type: GlyphType, tint: Int = tintColor) {
        glyphType = type
        tintColor = tint
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val u = minOf(width, height) * 0.24f // base unit ~ 6-7dp

        when (glyphType) {
            GlyphType.PLUS -> {
                canvas.drawLine(cx - u, cy, cx + u, cy, strokePaint)
                canvas.drawLine(cx, cy - u, cx, cy + u, strokePaint)
            }

            GlyphType.CLOSE_X -> {
                val r = u * 0.85f
                canvas.drawLine(cx - r, cy - r, cx + r, cy + r, strokePaint)
                canvas.drawLine(cx + r, cy - r, cx - r, cy + r, strokePaint)
            }

            GlyphType.SCREEN_SHARE -> {
                val box = RectF(cx - u * 1.1f, cy - u * 0.88f, cx + u * 1.1f, cy + u * 0.88f)
                canvas.drawRoundRect(box, 2.8f * density, 2.8f * density, strokePaint)
                // Arrow pointing up inside screen
                val ayTop = cy - u * 0.42f
                val ayBot = cy + u * 0.45f
                canvas.drawLine(cx, ayBot, cx, ayTop, strokePaint)
                canvas.drawLine(cx - u * 0.36f, ayTop + u * 0.36f, cx, ayTop, strokePaint)
                canvas.drawLine(cx + u * 0.36f, ayTop + u * 0.36f, cx, ayTop, strokePaint)
            }

            GlyphType.MIC_ON, GlyphType.MIC_OFF -> {
                // Capsule body
                val capRect = RectF(cx - u * 0.42f, cy - u * 1.0f, cx + u * 0.42f, cy + u * 0.18f)
                canvas.drawRoundRect(capRect, u * 0.42f, u * 0.42f, strokePaint)
                // Outer U cradle
                val arcRect = RectF(cx - u * 0.80f, cy - u * 0.38f, cx + u * 0.80f, cy + u * 0.62f)
                canvas.drawArc(arcRect, 0f, 180f, false, strokePaint)
                // Stem & base
                canvas.drawLine(cx, cy + u * 0.62f, cx, cy + u * 1.02f, strokePaint)
                canvas.drawLine(cx - u * 0.45f, cy + u * 1.02f, cx + u * 0.45f, cy + u * 1.02f, strokePaint)
                if (glyphType == GlyphType.MIC_OFF) {
                    canvas.drawLine(cx - u * 1.05f, cy - u * 0.95f, cx + u * 1.05f, cy + u * 0.95f, strokePaint)
                }
            }

            GlyphType.CAPTIONS -> {
                val box = RectF(cx - u * 1.05f, cy - u * 0.85f, cx + u * 1.05f, cy + u * 0.85f)
                canvas.drawRoundRect(box, 3f * density, 3f * density, strokePaint)
                canvas.drawLine(cx - u * 0.55f, cy - u * 0.25f, cx + u * 0.55f, cy - u * 0.25f, strokePaint)
                canvas.drawLine(cx - u * 0.55f, cy + u * 0.25f, cx + u * 0.15f, cy + u * 0.25f, strokePaint)
            }

            GlyphType.SPEAKER_ON, GlyphType.SPEAKER_OFF -> {
                val spk = Path().apply {
                    moveTo(cx - u * 0.95f, cy - u * 0.35f)
                    lineTo(cx - u * 0.45f, cy - u * 0.35f)
                    lineTo(cx + u * 0.15f, cy - u * 0.85f)
                    lineTo(cx + u * 0.15f, cy + u * 0.85f)
                    lineTo(cx - u * 0.45f, cy + u * 0.35f)
                    lineTo(cx - u * 0.95f, cy + u * 0.35f)
                    close()
                }
                canvas.drawPath(spk, strokePaint)
                if (glyphType == GlyphType.SPEAKER_ON) {
                    val w1 = RectF(cx + u * 0.22f, cy - u * 0.42f, cx + u * 0.68f, cy + u * 0.42f)
                    val w2 = RectF(cx + u * 0.30f, cy - u * 0.78f, cx + u * 1.05f, cy + u * 0.78f)
                    canvas.drawArc(w1, -50f, 100f, false, strokePaint)
                    canvas.drawArc(w2, -55f, 110f, false, strokePaint)
                } else {
                    canvas.drawLine(cx + u * 0.45f, cy - u * 0.4f, cx + u * 1.05f, cy + u * 0.4f, strokePaint)
                    canvas.drawLine(cx + u * 1.05f, cy - u * 0.4f, cx + u * 0.45f, cy + u * 0.4f, strokePaint)
                }
            }
        }
    }
}
