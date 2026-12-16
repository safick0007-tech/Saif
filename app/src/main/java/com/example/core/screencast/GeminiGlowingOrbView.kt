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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Zero-allocation hardware-accelerated Google Gemini Live glowing orb / pill.
 *
 * Pre-allocates all Shaders, Paints, Paths, and Matrices outside `onDraw()` and uses hardware
 * acceleration (no `LAYER_TYPE_SOFTWARE`) so it runs smoothly for hours with zero JNI/bitmap OOM.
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
    private var lastVisualModeKey: Int = -1
    private var lastDrawTickMs: Long = 0L

    private val density = resources.displayMetrics.density
    private val clipPath = Path()
    private val shapeRect = RectF()
    private val haloRect = RectF()
    private val shaderMatrix = Matrix()
    private val driftMatrix = Matrix()

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val auroraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val staticGlossPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(185, 255, 255, 255)
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2.6f * density
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        color = Color.argb(165, 255, 255, 255)
    }

    // Cached shaders rebuilt ONLY on size/mode change (never inside 60fps onDraw!)
    private var cachedSweepShader: SweepGradient? = null
    private var cachedDriftHighlight: RadialGradient? = null
    private var cachedStaticGloss: RadialGradient? = null
    private var cachedIdleHalo: RadialGradient? = null
    private var cachedSpeakingHalo: RadialGradient? = null
    private var cachedMutedHalo: RadialGradient? = null
    private var cachedShieldHalo: RadialGradient? = null
    private var cachedRainbowHalo: RadialGradient? = null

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
        duration = 2_600L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { anim ->
            val now = android.os.SystemClock.uptimeMillis()
            // Smooth 30fps cap prevents excessive UI-thread render churn over long sessions
            if (now - lastDrawTickMs < 32L) return@addUpdateListener
            lastDrawTickMs = now

            phaseDeg = anim.animatedValue as Float
            val targetVoice = when {
                isMicMuted -> 0f
                voiceLevel > 0.10f -> voiceLevel.coerceIn(0f, 1f)
                else -> 0f
            }
            smoothedVoice = if (targetVoice > smoothedVoice) {
                smoothedVoice * 0.40f + targetVoice * 0.60f
            } else {
                smoothedVoice * 0.86f + targetVoice * 0.14f
            }
            invalidate()
        }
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

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildSizeShaders(w.toFloat(), h.toFloat())
        lastVisualModeKey = -1
    }

    private fun rebuildSizeShaders(w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        val cx = w * 0.5f
        val cy = h * 0.5f
        val maxDim = maxOf(w, h)
        val haloRadius = (maxDim * 0.56f).coerceAtLeast(8f)

        cachedSweepShader = SweepGradient(cx, cy, auroraColors, null)
        cachedDriftHighlight = RadialGradient(
            cx,
            cy,
            maxDim * 0.54f,
            intArrayOf(
                Color.argb(190, 255, 255, 255),
                Color.argb(42, 255, 255, 255),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        cachedStaticGloss = RadialGradient(
            w * 0.36f,
            h * 0.28f,
            maxDim * 0.58f,
            intArrayOf(Color.argb(230, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        cachedIdleHalo = RadialGradient(
            cx, cy, haloRadius,
            intArrayOf(Color.argb(115, 110, 168, 255), Color.TRANSPARENT),
            floatArrayOf(0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        cachedSpeakingHalo = RadialGradient(
            cx, cy, haloRadius,
            intArrayOf(Color.argb(155, 59, 130, 246), Color.TRANSPARENT),
            floatArrayOf(0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        cachedMutedHalo = RadialGradient(
            cx, cy, haloRadius,
            intArrayOf(Color.argb(70, 148, 163, 184), Color.TRANSPARENT),
            floatArrayOf(0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        cachedShieldHalo = RadialGradient(
            cx, cy, haloRadius,
            intArrayOf(Color.argb(125, 245, 158, 11), Color.TRANSPARENT),
            floatArrayOf(0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        cachedRainbowHalo = RadialGradient(
            cx, cy, haloRadius,
            intArrayOf(Color.argb(165, 0, 212, 255), Color.argb(105, 168, 85, 247), Color.TRANSPARENT),
            floatArrayOf(0.32f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun ensureBaseGradientForMode(w: Float, h: Float) {
        val modeKey = when {
            isSafetyShield -> 3
            isMicMuted -> 2
            isJarvisSpeaking -> 1
            else -> 0
        }
        if (modeKey == lastVisualModeKey && basePaint.shader != null) return
        lastVisualModeKey = modeKey

        val baseTop = when (modeKey) {
            2 -> Color.parseColor("#E8EDF4")
            3 -> Color.parseColor("#FFF4D6")
            else -> Color.parseColor("#FFFFFF")
        }
        val baseMid = when (modeKey) {
            2 -> Color.parseColor("#CBD5E1")
            3 -> Color.parseColor("#FDE68A")
            1 -> Color.parseColor("#B8DBFF")
            else -> Color.parseColor("#D8EAFF")
        }
        val baseBottom = when (modeKey) {
            2 -> Color.parseColor("#8A99AD")
            3 -> Color.parseColor("#F59E0B")
            1 -> Color.parseColor("#3B82F6")
            else -> Color.parseColor("#5B9BFF")
        }
        basePaint.shader = LinearGradient(
            0f,
            0f,
            w * 0.72f,
            h,
            intArrayOf(baseTop, baseMid, baseBottom),
            floatArrayOf(0.05f, 0.56f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (cachedSweepShader == null) rebuildSizeShaders(w, h)
        ensureBaseGradientForMode(w, h)

        val cx = w * 0.5f
        val cy = h * 0.5f
        val pad = 5f * density
        val radRad = phaseDeg * (PI / 180.0)
        val wave = (0.5f + 0.5f * sin(radRad * 2.0)).toFloat()

        val activePulse = when {
            isMicMuted -> 0f
            smoothedVoice > 0.08f -> smoothedVoice * 3.0f * density
            isJarvisSpeaking -> (0.8f + wave * 1.4f) * density
            else -> 0f
        }
        val inset = (pad - activePulse * 0.45f).coerceAtLeast(2.2f * density)
        shapeRect.set(inset, inset, w - inset, h - inset)
        val corner = minOf(shapeRect.width(), shapeRect.height()) * 0.5f

        // 1. Soft atmospheric outer halo (cached shader — zero allocation!)
        haloPaint.shader = when {
            isSafetyShield -> cachedShieldHalo
            isMicMuted -> cachedMutedHalo
            smoothedVoice > 0.14f -> cachedRainbowHalo
            isJarvisSpeaking -> cachedSpeakingHalo
            else -> cachedIdleHalo
        }
        haloRect.set(
            shapeRect.left - 3f * density,
            shapeRect.top - 3f * density,
            shapeRect.right + 3f * density,
            shapeRect.bottom + 3f * density
        )
        canvas.drawRoundRect(haloRect, corner + 3f * density, corner + 3f * density, haloPaint)

        // 2. Clip inner glowing surface
        clipPath.reset()
        clipPath.addRoundRect(shapeRect, corner, corner, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        // Base pearl white -> Gemini sky-cobalt gradient
        canvas.drawRect(shapeRect, basePaint)

        // 3. Swirling Multi-Color Living Voice Aurora when User Speaks
        val colorEnergy = when {
            isMicMuted -> 0f
            smoothedVoice > 0.09f -> ((smoothedVoice - 0.06f) * 1.45f).coerceIn(0.30f, 1f)
            isExecuting -> 0.65f
            isJarvisSpeaking -> 0.24f + wave * 0.20f
            else -> 0f
        }

        val sweep = cachedSweepShader
        if (colorEnergy > 0.02f && sweep != null) {
            shaderMatrix.reset()
            val rotSpeed = if (smoothedVoice > 0.14f) phaseDeg * 2.5f else phaseDeg
            shaderMatrix.setRotate(rotSpeed, cx, cy)
            sweep.setLocalMatrix(shaderMatrix)

            auroraPaint.shader = sweep
            auroraPaint.alpha = (colorEnergy * 235f).toInt().coerceIn(0, 235)
            canvas.drawRect(shapeRect, auroraPaint)

            val drift = cachedDriftHighlight
            if (drift != null) {
                val dx = (cos(radRad * 2.0) * shapeRect.width() * 0.12).toFloat()
                val dy = (sin(radRad * 2.0) * shapeRect.height() * 0.10).toFloat()
                driftMatrix.reset()
                driftMatrix.setTranslate(dx, dy)
                drift.setLocalMatrix(driftMatrix)
                highlightPaint.shader = drift
                canvas.drawRect(shapeRect, highlightPaint)
            }
        } else {
            val gloss = cachedStaticGloss
            if (gloss != null) {
                staticGlossPaint.shader = gloss
                canvas.drawRect(shapeRect, staticGlossPaint)
            }
        }

        if (isPillShape && (smoothedVoice > 0.12f || isJarvisSpeaking)) {
            val barCount = 5
            val span = 26f * density
            val startX = cx - span * 0.5f
            val step = span / (barCount - 1)
            val amp = (if (smoothedVoice > 0.12f) smoothedVoice else 0.42f) * 9.5f * density
            for (b in 0 until barCount) {
                val bx = startX + b * step
                val localWave = sin(radRad * 3.0 + b * 1.1).toFloat()
                val halfH = (3.2f * density) + abs(localWave) * amp
                canvas.drawLine(bx, cy - halfH, bx, cy + halfH, barPaint)
            }
        }

        canvas.restore()

        // 4. Crisp outer pearl rim
        canvas.drawRoundRect(shapeRect, corner, corner, rimPaint)
    }
}

/**
 * Crisp vector-drawn icon button for the floating Gemini Live controls.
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
    private val shapeRect = RectF()
    private val arcRect = RectF()
    private val speakerPath = Path()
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
            if (field == value) return
            field = value
            strokePaint.color = value
            fillPaint.color = value
            invalidate()
        }

    fun setGlyph(type: GlyphType, tint: Int = tintColor) {
        if (glyphType == type && tintColor == tint) return
        glyphType = type
        strokePaint.color = tint
        fillPaint.color = tint
        tintColor = tint
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val u = minOf(width, height) * 0.24f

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
                shapeRect.set(cx - u * 1.1f, cy - u * 0.88f, cx + u * 1.1f, cy + u * 0.88f)
                canvas.drawRoundRect(shapeRect, 2.8f * density, 2.8f * density, strokePaint)
                val ayTop = cy - u * 0.42f
                val ayBot = cy + u * 0.45f
                canvas.drawLine(cx, ayBot, cx, ayTop, strokePaint)
                canvas.drawLine(cx - u * 0.36f, ayTop + u * 0.36f, cx, ayTop, strokePaint)
                canvas.drawLine(cx + u * 0.36f, ayTop + u * 0.36f, cx, ayTop, strokePaint)
            }

            GlyphType.MIC_ON, GlyphType.MIC_OFF -> {
                shapeRect.set(cx - u * 0.42f, cy - u * 1.0f, cx + u * 0.42f, cy + u * 0.18f)
                canvas.drawRoundRect(shapeRect, u * 0.42f, u * 0.42f, strokePaint)
                arcRect.set(cx - u * 0.80f, cy - u * 0.38f, cx + u * 0.80f, cy + u * 0.62f)
                canvas.drawArc(arcRect, 0f, 180f, false, strokePaint)
                canvas.drawLine(cx, cy + u * 0.62f, cx, cy + u * 1.02f, strokePaint)
                canvas.drawLine(cx - u * 0.45f, cy + u * 1.02f, cx + u * 0.45f, cy + u * 1.02f, strokePaint)
                if (glyphType == GlyphType.MIC_OFF) {
                    canvas.drawLine(cx - u * 1.05f, cy - u * 0.95f, cx + u * 1.05f, cy + u * 0.95f, strokePaint)
                }
            }

            GlyphType.CAPTIONS -> {
                shapeRect.set(cx - u * 1.05f, cy - u * 0.85f, cx + u * 1.05f, cy + u * 0.85f)
                canvas.drawRoundRect(shapeRect, 3f * density, 3f * density, strokePaint)
                canvas.drawLine(cx - u * 0.55f, cy - u * 0.25f, cx + u * 0.55f, cy - u * 0.25f, strokePaint)
                canvas.drawLine(cx - u * 0.55f, cy + u * 0.25f, cx + u * 0.15f, cy + u * 0.25f, strokePaint)
            }

            GlyphType.SPEAKER_ON, GlyphType.SPEAKER_OFF -> {
                speakerPath.reset()
                speakerPath.moveTo(cx - u * 0.95f, cy - u * 0.35f)
                speakerPath.lineTo(cx - u * 0.45f, cy - u * 0.35f)
                speakerPath.lineTo(cx + u * 0.15f, cy - u * 0.85f)
                speakerPath.lineTo(cx + u * 0.15f, cy + u * 0.85f)
                speakerPath.lineTo(cx - u * 0.45f, cy + u * 0.35f)
                speakerPath.lineTo(cx - u * 0.95f, cy + u * 0.35f)
                speakerPath.close()
                canvas.drawPath(speakerPath, strokePaint)
                if (glyphType == GlyphType.SPEAKER_ON) {
                    shapeRect.set(cx + u * 0.22f, cy - u * 0.42f, cx + u * 0.68f, cy + u * 0.42f)
                    arcRect.set(cx + u * 0.30f, cy - u * 0.78f, cx + u * 1.05f, cy + u * 0.78f)
                    canvas.drawArc(shapeRect, -50f, 100f, false, strokePaint)
                    canvas.drawArc(arcRect, -55f, 110f, false, strokePaint)
                } else {
                    canvas.drawLine(cx + u * 0.45f, cy - u * 0.4f, cx + u * 1.05f, cy + u * 0.4f, strokePaint)
                    canvas.drawLine(cx + u * 1.05f, cy - u * 0.4f, cx + u * 0.45f, cy + u * 0.4f, strokePaint)
                }
            }
        }
    }
}
