package com.example.ui.components

import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.PathMeasure
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AssistantSettings
import com.example.ui.theme.LocalJarvisPalette
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.min

/**
 * Glossy Curved Holographic Live Captions overlay wrapping clockwise along an inverted-U /
 * horseshoe arch around the central Arc Reactor, dynamically synced to all 7 animated HUD models.
 */
@Composable
fun HolographicArchCaptionsOverlay(
    captionText: String,
    isSpeaking: Boolean,
    audioLevel: Float,
    enabled: Boolean,
    fontSizeSp: Float,
    hasBottomAvatar: Boolean,
    captionUpdatedAtMs: Long = 0L,
    modifier: Modifier = Modifier
) {
    val palette = LocalJarvisPalette.current
    val sanitizedIncoming = remember(captionText) { sanitizeArchCaptionText(captionText) }

    var activeDisplayText by remember { mutableStateOf("") }
    var archVisible by remember { mutableStateOf(false) }
    var hadAudioThisTurn by remember { mutableStateOf(false) }

    // Display Gemini response text on the curved arch IMMEDIATELY upon arrival (without waiting for audio),
    // stay visible throughout speech, and fade out smoothly 3 seconds after speaking finishes.
    LaunchedEffect(enabled, isSpeaking, sanitizedIncoming, captionUpdatedAtMs) {
        if (!enabled) {
            archVisible = false
            hadAudioThisTurn = false
            return@LaunchedEffect
        }
        if (isSpeaking && sanitizedIncoming.isNotBlank()) {
            activeDisplayText = sanitizedIncoming
            archVisible = true
            hadAudioThisTurn = true
        } else if (sanitizedIncoming.isNotBlank() && captionUpdatedAtMs > 0L) {
            val isNewArrival = sanitizedIncoming != activeDisplayText || !hadAudioThisTurn
            activeDisplayText = sanitizedIncoming
            archVisible = true
            if (hadAudioThisTurn) {
                delay(3_000L)
                archVisible = false
                hadAudioThisTurn = false
            } else if (isNewArrival) {
                val readHoldMs = (3_800L + sanitizedIncoming.length * 36L).coerceIn(4_500L, 10_000L)
                delay(readHoldMs)
                archVisible = false
            }
        } else if (!isSpeaking && archVisible) {
            delay(3_000L)
            archVisible = false
            hadAudioThisTurn = false
        }
    }

    val masterAlpha by animateFloatAsState(
        targetValue = if (enabled && archVisible && activeDisplayText.isNotBlank()) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (archVisible) 380 else 850,
            easing = FastOutSlowInEasing
        ),
        label = "arch_caption_alpha"
    )

    // When fully idle & faded out, skip all GPU work and keep the Arc Reactor HUD completely clean
    if (masterAlpha <= 0.005f || activeDisplayText.isBlank()) {
        return
    }

    val phrases = remember(activeDisplayText) {
        splitIntoArchPhrases(activeDisplayText)
    }

    // Track current phrase index and continuous clockwise scroll progress (in normalized arch units)
    var phraseIndex by remember { mutableIntStateOf(0) }
    var normalizedProgress by remember { mutableFloatStateOf(0f) }

    // Reset glide smoothly only when a brand-new utterance begins (not on Live Soul incremental appends)
    var lastUtterancePrefix by remember { mutableStateOf("") }
    LaunchedEffect(activeDisplayText) {
        val prefix = activeDisplayText.take(18)
        val isIncrementalAppend = lastUtterancePrefix.isNotEmpty() &&
            activeDisplayText.startsWith(lastUtterancePrefix)
        if (!isIncrementalAppend) {
            phraseIndex = 0
            normalizedProgress = 0.06f
        } else if (phraseIndex >= phrases.size) {
            phraseIndex = (phrases.size - 1).coerceAtLeast(0)
        }
        lastUtterancePrefix = prefix
    }

    // Smooth 60fps clockwise flow along the arch (lower-left -> over top -> lower-right)
    LaunchedEffect(archVisible, isSpeaking, phrases) {
        var lastFrameNs = 0L
        while (archVisible) {
            withFrameNanos { frameNs ->
                if (lastFrameNs != 0L) {
                    val dtSec = ((frameNs - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.06f)
                    val safeIdx = phraseIndex.coerceIn(0, (phrases.size - 1).coerceAtLeast(0))
                    val curPhrase = phrases.getOrElse(safeIdx) { activeDisplayText }
                    val baseDurationSec = (4.6f + curPhrase.length * 0.045f).coerceIn(4.8f, 8.8f)
                    val speedMultiplier = if (isSpeaking) 1.0f else 0.38f
                    normalizedProgress += (dtSec / baseDurationSec) * speedMultiplier

                    if (normalizedProgress >= 1f) {
                        if (isSpeaking) {
                            normalizedProgress = 0f
                            phraseIndex = if (phrases.size > 1) {
                                (safeIdx + 1) % phrases.size
                            } else {
                                0
                            }
                        } else {
                            normalizedProgress = 0.99f
                        }
                    }
                }
                lastFrameNs = frameNs
            }
        }
    }

    // Subtle animated holographic shimmer sweep
    val shimmerTransition = rememberInfiniteTransition(label = "arch_holo_shimmer")
    val shimmerPhase by shimmerTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "arch_shimmer_phase"
    )

    val voicePulse by animateFloatAsState(
        targetValue = if (isSpeaking) (0.55f + audioLevel * 0.45f).coerceIn(0.5f, 1f) else 0.35f,
        animationSpec = tween(durationMillis = 160),
        label = "arch_voice_pulse"
    )

    val safePhrase = phrases.getOrElse(phraseIndex.coerceIn(0, (phrases.size - 1).coerceAtLeast(0))) {
        activeDisplayText
    }

    // Reusable native Paint & Path objects to avoid per-frame GC churn
    val archPath = remember { AndroidPath() }
    val pathMeasure = remember { PathMeasure() }
    val arcBounds = remember { RectF() }

    val trackGlowPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    }
    val trackCorePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    }
    val trackSpecularPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    }
    val textBloomPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL_AND_STROKE
            strokeJoin = Paint.Join.ROUND
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            isSubpixelText = true
            isLinearText = true
        }
    }
    val textCorePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            isSubpixelText = true
            isLinearText = true
        }
    }
    val textGleamPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            isSubpixelText = true
            isLinearText = true
        }
    }
    val fadeMaskPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
    }

    // Theme-synced native ARGB colors for active model
    val cStartArgb = palette.captionStart.toArgb()
    val cMidArgb = palette.captionMid.toArgb()
    val cGlintArgb = palette.captionGlint.toArgb()
    val cHaloArgb = palette.captionHalo.toArgb()

    Canvas(
        modifier = modifier
            .testTag("holographic_arch_captions_overlay")
            .semantics { contentDescription = "Holographic live captions: $safePhrase" }
    ) {
        val w = size.width
        val h = size.height
        if (w <= 40f || h <= 40f) return@Canvas

        // ---- 1. Build Exact Inverted-U / Horseshoe Arch Path Around the Arc Reactor ----
        val cx = w / 2f
        val topMarginPx = 15.dp.toPx()
        val reactorTopPadPx = 22.dp.toPx()
        val reactorHalfPx = 134.dp.toPx()
        val reactorCenterY = (reactorTopPadPx + reactorHalfPx).coerceAtMost(h * 0.48f)

        val horizontalMarginPx = 14.dp.toPx()
        val rx = min((w / 2f) - horizontalMarginPx, 156.dp.toPx()).coerceAtLeast(110.dp.toPx())
        val ry = (reactorCenterY - topMarginPx).coerceIn(112.dp.toPx(), 148.dp.toPx())

        val bottomClearancePx = if (hasBottomAvatar) 96.dp.toPx() else 90.dp.toPx()
        val yBottom = (h - bottomClearancePx).coerceAtLeast(reactorCenterY + 58.dp.toPx())
        val legHeight = (yBottom - reactorCenterY).coerceAtLeast(40.dp.toPx())

        val lowerTaper = 0.91f
        val flankBulge = 1.025f

        archPath.reset()
        archPath.moveTo(cx - rx * lowerTaper, yBottom)
        archPath.cubicTo(
            cx - rx * flankBulge, yBottom - legHeight * 0.34f,
            cx - rx, reactorCenterY + legHeight * 0.34f,
            cx - rx, reactorCenterY
        )
        arcBounds.set(cx - rx, reactorCenterY - ry, cx + rx, reactorCenterY + ry)
        archPath.arcTo(arcBounds, 180f, 180f, false)
        archPath.cubicTo(
            cx + rx, reactorCenterY + legHeight * 0.34f,
            cx + rx * flankBulge, yBottom - legHeight * 0.34f,
            cx + rx * lowerTaper, yBottom
        )

        pathMeasure.setPath(archPath, false)
        val totalPathLen = pathMeasure.length
        if (totalPathLen <= 10f) return@Canvas

        // ---- 2. Configure Native Paints for Glossy Neon Hologram + Bangla/English Shaping ----
        val clampedSizeSp = fontSizeSp.coerceIn(11f, 16f)
        val textSizePx = clampedSizeSp.sp.toPx()
        val containsBengali = safePhrase.any { it in '\u0980'..'\u09FF' }
        val safeLetterSpacing = if (containsBengali) 0f else 0.035f

        textBloomPaint.textSize = textSizePx
        textBloomPaint.letterSpacing = safeLetterSpacing
        textBloomPaint.strokeWidth = 2.6.dp.toPx()

        textCorePaint.textSize = textSizePx
        textCorePaint.letterSpacing = safeLetterSpacing

        textGleamPaint.textSize = textSizePx
        textGleamPaint.letterSpacing = safeLetterSpacing

        val measuredTextWidth = textCorePaint.measureText(safePhrase)
        val startOffset = (-measuredTextWidth * 0.55f).coerceAtLeast(-totalPathLen * 0.52f)
        val endOffset = totalPathLen + 26.dp.toPx()
        val currentHOffset = startOffset + (endOffset - startOffset) * normalizedProgress
        val vOffsetCenter = (textCorePaint.textSize * 0.34f)

        // Animated glossy theme-matched gradient shimmer across the arch
        val shimmerShiftX = (shimmerPhase - 0.5f) * w * 1.35f
        val glossyTextShader = LinearGradient(
            shimmerShiftX,
            topMarginPx,
            shimmerShiftX + w * 1.05f,
            yBottom,
            intArrayOf(cStartArgb, cMidArgb, cGlintArgb, cStartArgb, cMidArgb),
            floatArrayOf(0f, 0.28f, 0.50f, 0.72f, 1f),
            Shader.TileMode.MIRROR
        )

        val trackShader = LinearGradient(
            cx - rx,
            topMarginPx,
            cx + rx,
            yBottom,
            intArrayOf(
                withAlpha(cMidArgb, 185),
                withAlpha(cStartArgb, 220),
                withAlpha(cGlintArgb, 210),
                withAlpha(cStartArgb, 220),
                withAlpha(cMidArgb, 185)
            ),
            floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f),
            Shader.TileMode.CLAMP
        )

        drawIntoCanvas { composeCanvas ->
            val nativeCanvas = composeCanvas.nativeCanvas
            val layerId = nativeCanvas.saveLayer(0f, 0f, w, h, null)

            // 2A. Faint Translucent Glossy Glass-Like Holographic Track along the Arch
            val trackVisibility = masterAlpha * voicePulse
            trackGlowPaint.shader = trackShader
            trackGlowPaint.strokeWidth = 18.dp.toPx()
            trackGlowPaint.alpha = (22f * trackVisibility).toInt().coerceIn(0, 255)
            nativeCanvas.drawPath(archPath, trackGlowPaint)

            trackCorePaint.shader = trackShader
            trackCorePaint.strokeWidth = 1.4.dp.toPx()
            trackCorePaint.alpha = (72f * trackVisibility).toInt().coerceIn(0, 255)
            nativeCanvas.drawPath(archPath, trackCorePaint)

            trackSpecularPaint.color = withAlpha(cStartArgb, (46f * trackVisibility).toInt().coerceIn(0, 255))
            trackSpecularPaint.strokeWidth = 0.75.dp.toPx()
            nativeCanvas.drawPath(archPath, trackSpecularPaint)

            // 2B. Soft Glowing Outer Neon Halo (Theme-Matched Hologram Bloom)
            val haloAlpha = (145f * masterAlpha * (0.78f + 0.22f * voicePulse)).toInt().coerceIn(0, 255)
            textBloomPaint.color = withAlpha(cHaloArgb, (84f * masterAlpha).toInt().coerceIn(0, 255))
            textBloomPaint.setShadowLayer(
                13.dp.toPx(),
                0f,
                0f,
                withAlpha(cHaloArgb, haloAlpha)
            )
            nativeCanvas.drawTextOnPath(safePhrase, archPath, currentHOffset, vOffsetCenter, textBloomPaint)

            // 2C. Crisp Glossy Shimmer Core Text
            textCorePaint.shader = glossyTextShader
            textCorePaint.alpha = (255f * masterAlpha).toInt().coerceIn(0, 255)
            textCorePaint.setShadowLayer(
                5.dp.toPx(),
                0f,
                0f,
                withAlpha(cHaloArgb, (175f * masterAlpha).toInt().coerceIn(0, 255))
            )
            nativeCanvas.drawTextOnPath(safePhrase, archPath, currentHOffset, vOffsetCenter, textCorePaint)

            // 2D. Subtle Specular Glass Top Sheen
            textGleamPaint.color = AndroidColor.argb(
                (68f * masterAlpha).toInt().coerceIn(0, 255),
                0xFF, 0xFF, 0xFF
            )
            textGleamPaint.clearShadowLayer()
            nativeCanvas.drawTextOnPath(
                safePhrase,
                archPath,
                currentHOffset,
                vOffsetCenter - 0.7.dp.toPx(),
                textGleamPaint
            )

            // 2E. Soft Fade-In at Lower-Left Entry & Soft Fade-Out at Lower-Right Exit via DST_IN Alpha Mask
            val fadeZonePx = 68.dp.toPx().coerceAtMost(legHeight * 0.92f)
            val fadeStartY = (yBottom - fadeZonePx).coerceAtLeast(reactorCenterY)
            fadeMaskPaint.shader = LinearGradient(
                0f,
                fadeStartY,
                0f,
                yBottom + 4.dp.toPx(),
                intArrayOf(
                    AndroidColor.argb(255, 255, 255, 255),
                    AndroidColor.argb(215, 255, 255, 255),
                    AndroidColor.argb(90, 255, 255, 255),
                    AndroidColor.argb(0, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.35f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            nativeCanvas.drawRect(0f, fadeStartY, w, h, fadeMaskPaint)

            nativeCanvas.restoreToCount(layerId)
        }
    }
}

private fun withAlpha(argb: Int, alpha: Int): Int {
    return (alpha.coerceIn(0, 255) shl 24) or (argb and 0x00FFFFFF)
}

private fun sanitizeArchCaptionText(raw: String): String {
    return raw
        .replace(Regex("```[\\s\\S]*?```"), " ")
        .replace(Regex("[#*_`>]"), " ")
        .replace('\n', ' ')
        .replace(Regex("\\s+"), " ")
        .trim()
}

private fun splitIntoArchPhrases(text: String): List<String> {
    if (text.length <= 66) return listOf(text)

    val sentences = text
        .split(Regex("(?<=[।.!?])\\s+"))
        .map { it.trim() }
        .filter { it.isNotBlank() }

    val result = mutableListOf<String>()
    val maxChars = 64

    for (sentence in sentences) {
        if (sentence.length <= maxChars) {
            result.add(sentence)
        } else {
            val words = sentence.split(" ")
            val current = StringBuilder()
            for (word in words) {
                if (current.isEmpty()) {
                    current.append(word)
                } else if (current.length + 1 + word.length <= maxChars) {
                    current.append(' ').append(word)
                } else {
                    result.add(current.toString().trim())
                    current.clear()
                    current.append(word)
                }
            }
            if (current.isNotEmpty()) {
                result.add(current.toString().trim())
            }
        }
    }

    return result.ifEmpty { listOf(text) }
}

@Composable
fun HolographicCaptionsSettingsCard(
    settings: AssistantSettings,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onPreviewCaption: (String) -> Unit
) {
    val palette = LocalJarvisPalette.current
    val enabled = settings.holographicArchCaptionsEnabled
    val sizeSp = settings.holographicCaptionSizeSp.coerceIn(11f, 16f)
    val sizeTierLabel = when {
        sizeSp <= 12.2f -> "Small"
        sizeSp >= 14.6f -> "Medium"
        else -> "Balanced"
    }

    HudGlassCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Default.ClosedCaption,
                    contentDescription = null,
                    tint = if (enabled) palette.primaryBright else palette.textSecondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "HOLOGRAPHIC ARCH CAPTIONS",
                    style = MaterialTheme.typography.labelLarge.copy(color = palette.primaryBright)
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (enabled) palette.statusActive.copy(alpha = 0.2f) else palette.bgDeep,
                border = BorderStroke(1.dp, if (enabled) palette.statusActive else palette.borderPrimary),
                modifier = Modifier.testTag("holographic_arch_captions_badge")
            ) {
                Text(
                    text = if (enabled) "ON" else "OFF",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = if (enabled) palette.statusActive else palette.textSecondary,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "Projects glossy neon Bangla & English live captions clockwise along the curved arch wrapping around the Arc Reactor during Standard Voice and Live Soul Mode. Auto-fades 3s after speech ends.",
            style = MaterialTheme.typography.bodySmall.copy(color = palette.textSecondary)
        )

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Holographic Arch Captions (${if (enabled) "ON" else "OFF"})",
                style = MaterialTheme.typography.bodyMedium.copy(color = palette.textPrimary),
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = enabled,
                onCheckedChange = { checked ->
                    onUpdateSettings { it.copy(holographicArchCaptionsEnabled = checked) }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = palette.bgDeep,
                    checkedTrackColor = palette.primary
                ),
                modifier = Modifier.testTag("holographic_arch_captions_switch")
            )
        }

        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Caption Size: $sizeTierLabel (${String.format(Locale.US, "%.1f", sizeSp)} sp)",
                style = MaterialTheme.typography.labelMedium.copy(color = palette.accentBright)
            )
            Text(
                text = "Small  ↔  Medium",
                style = MaterialTheme.typography.labelSmall.copy(color = palette.textSecondary)
            )
        }

        Slider(
            value = sizeSp,
            onValueChange = { nextSize ->
                onUpdateSettings { it.copy(holographicCaptionSizeSp = nextSize.coerceIn(11f, 16f)) }
            },
            valueRange = 11f..16f,
            steps = 9,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = palette.accentBright,
                activeTrackColor = palette.primary,
                inactiveTrackColor = palette.borderPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("holographic_caption_size_slider")
        )

        Spacer(Modifier.height(4.dp))
        OutlinedButton(
            onClick = {
                val sample = if (settings.languageMode == "EN") {
                    "Mark-LVII Holographic Arch Captions online. All systems nominal, Sir."
                } else {
                    "মার্ক-৫৭ হলোগ্রাফিক লাইভ ক্যাপশন চালু আছে, স্যার। সব সিস্টেম প্রস্তুত।"
                }
                onPreviewCaption(sample)
            },
            enabled = enabled,
            border = BorderStroke(1.dp, if (enabled) palette.primary else palette.borderPrimary),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("preview_arch_captions_button")
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                tint = if (enabled) palette.primaryBright else palette.textSecondary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Test Holographic Arch Voice",
                color = if (enabled) palette.primaryBright else palette.textSecondary,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
