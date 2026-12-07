package com.example.ui.components

import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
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

/**
 * Pure, Shadow-Free Floating Holographic Live Captions positioned straight above the Iron Man logo.
 *
 * - Zero box, zero background plate, zero border rails, zero blur/drop-shadow, zero standby line.
 * - Only crisp, luminous holographic text floating smoothly straight across while Iron Man speaks,
 *   then softly dissolving into pure empty space when silent.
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
    val sanitizedIncoming = remember(captionText) { sanitizeHudCaptionText(captionText) }

    var activeDisplayText by remember { mutableStateOf("") }
    var barVisible by remember { mutableStateOf(false) }
    var hadAudioThisTurn by remember { mutableStateOf(false) }

    // Float smoothly while Iron Man is speaking (or during brief manual preview), then fade cleanly out
    LaunchedEffect(enabled, isSpeaking, sanitizedIncoming, captionUpdatedAtMs) {
        if (!enabled) {
            barVisible = false
            hadAudioThisTurn = false
            return@LaunchedEffect
        }
        if (isSpeaking && sanitizedIncoming.isNotBlank()) {
            activeDisplayText = sanitizedIncoming
            barVisible = true
            hadAudioThisTurn = true
        } else if (sanitizedIncoming.isNotBlank() && captionUpdatedAtMs > 0L) {
            val isNewArrival = sanitizedIncoming != activeDisplayText || !hadAudioThisTurn
            activeDisplayText = sanitizedIncoming
            barVisible = true
            if (hadAudioThisTurn) {
                delay(1_400L)
                barVisible = false
                hadAudioThisTurn = false
            } else if (isNewArrival) {
                val readHoldMs = (3_200L + sanitizedIncoming.length * 36L).coerceIn(3_600L, 9_000L)
                delay(readHoldMs)
                barVisible = false
            }
        } else if (!isSpeaking && barVisible) {
            delay(1_200L)
            barVisible = false
            hadAudioThisTurn = false
        }
    }

    val masterAlpha by animateFloatAsState(
        targetValue = if (enabled && barVisible && activeDisplayText.isNotBlank()) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (barVisible) 280 else 600,
            easing = FastOutSlowInEasing
        ),
        label = "holo_float_caption_alpha"
    )

    @Suppress("UNUSED_VARIABLE")
    val _unusedHints = Pair(hasBottomAvatar, audioLevel)

    // Keep height clean and draw NOTHING at all when silent or disabled
    if (!enabled) return

    val phrases = remember(activeDisplayText) {
        splitIntoHudPhrases(activeDisplayText)
    }

    var phraseIndex by remember { mutableIntStateOf(0) }
    var normalizedProgress by remember { mutableFloatStateOf(0f) }

    var lastUtterancePrefix by remember { mutableStateOf("") }
    LaunchedEffect(activeDisplayText) {
        val prefix = activeDisplayText.take(18)
        val isIncrementalAppend = lastUtterancePrefix.isNotEmpty() &&
            activeDisplayText.startsWith(lastUtterancePrefix)
        if (!isIncrementalAppend) {
            phraseIndex = 0
            normalizedProgress = 0f
        } else if (phraseIndex >= phrases.size) {
            phraseIndex = (phrases.size - 1).coerceAtLeast(0)
        }
        lastUtterancePrefix = prefix
    }

    // Smooth 60fps floating horizontal glide from right -> left straight across above the logo
    LaunchedEffect(barVisible, isSpeaking, phrases) {
        var lastFrameNs = 0L
        while (barVisible) {
            withFrameNanos { frameNs ->
                if (lastFrameNs != 0L) {
                    val dtSec = ((frameNs - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.06f)
                    val safeIdx = phraseIndex.coerceIn(0, (phrases.size - 1).coerceAtLeast(0))
                    val curPhrase = phrases.getOrElse(safeIdx) { activeDisplayText }
                    val baseDurationSec = (4.6f + curPhrase.length * 0.055f).coerceIn(4.8f, 10.5f)
                    val speedMultiplier = if (isSpeaking) 1.0f else 0.72f
                    normalizedProgress += (dtSec / baseDurationSec) * speedMultiplier

                    if (normalizedProgress >= 1f) {
                        if (phrases.size > 1) {
                            normalizedProgress = 0f
                            phraseIndex = (safeIdx + 1) % phrases.size
                        } else if (isSpeaking) {
                            normalizedProgress = 0f
                        } else {
                            normalizedProgress = 1f
                        }
                    }
                }
                lastFrameNs = frameNs
            }
        }
    }

    val shimmerTransition = rememberInfiniteTransition(label = "holo_float_shimmer")
    val shimmerPhase by shimmerTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "holo_float_shimmer_phase"
    )

    val safePhrase = phrases.getOrElse(phraseIndex.coerceIn(0, (phrases.size - 1).coerceAtLeast(0))) {
        activeDisplayText
    }

    // Pure razor-sharp holographic text paint — ZERO shadow layer, ZERO heavy outline blur
    val pureHoloTextPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            isSubpixelText = true
            isLinearText = true
            clearShadowLayer()
        }
    }
    val edgeFadePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
    }

    val cStartArgb = palette.captionStart.toArgb()
    val cMidArgb = palette.captionMid.toArgb()
    val cGlintArgb = palette.captionGlint.toArgb()

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(30.dp)
            .testTag("holographic_arch_captions_overlay")
            .semantics {
                contentDescription = if (masterAlpha > 0.05f && safePhrase.isNotBlank()) {
                    "Holographic floating captions: $safePhrase"
                } else {
                    ""
                }
            }
    ) {
        // Completely invisible when silent — zero box, zero shadow, zero standby line
        if (masterAlpha <= 0.008f || safePhrase.isBlank()) return@Canvas

        val w = size.width
        val h = size.height
        if (w <= 40f || h <= 12f) return@Canvas

        val sidePad = 10.dp.toPx()
        val viewportLeft = sidePad
        val viewportRight = w - sidePad
        val viewportWidth = (viewportRight - viewportLeft).coerceAtLeast(40f)
        val centerY = h * 0.5f

        val crispSizeSp = (fontSizeSp.coerceIn(11f, 16f) + 1.2f)
        val textSizePx = crispSizeSp.sp.toPx()
        val containsBengali = safePhrase.any { it in '\u0980'..'\u09FF' }

        pureHoloTextPaint.textSize = textSizePx
        pureHoloTextPaint.letterSpacing = if (containsBengali) 0f else 0.025f
        pureHoloTextPaint.clearShadowLayer()

        val measuredTextWidth = pureHoloTextPaint.measureText(safePhrase)
        val fm = pureHoloTextPaint.fontMetrics
        val baselineY = centerY - (fm.ascent + fm.descent) * 0.5f

        // Smooth continuous floating glide from right edge across to left edge ("ভেসে ভেসে যাবে")
        val startX = viewportRight + 12.dp.toPx()
        val endX = viewportLeft - measuredTextWidth - 12.dp.toPx()
        val textX = startX + (endX - startX) * normalizedProgress

        // Subtle luminous holographic color gradient across the pure text (zero shadow/blur)
        val shimmerShiftX = (shimmerPhase - 0.35f) * w * 1.35f
        pureHoloTextPaint.shader = LinearGradient(
            shimmerShiftX,
            0f,
            shimmerShiftX + w * 0.95f,
            h,
            intArrayOf(cStartArgb, cGlintArgb, AndroidColor.WHITE, cMidArgb, cStartArgb),
            floatArrayOf(0f, 0.30f, 0.50f, 0.72f, 1f),
            Shader.TileMode.MIRROR
        )
        pureHoloTextPaint.alpha = (255f * masterAlpha).toInt().coerceIn(0, 255)

        drawIntoCanvas { composeCanvas ->
            val nc = composeCanvas.nativeCanvas
            val layerId = nc.saveLayer(viewportLeft, 0f, viewportRight, h, null)

            // Draw ONLY crisp, pure holographic text — zero shadow, zero background box, zero border
            nc.drawText(safePhrase, textX, baselineY, pureHoloTextPaint)

            // Soft feathered dissolve at left & right edges so floating words appear/vanish seamlessly
            val fadeFraction = (24.dp.toPx() / viewportWidth).coerceIn(0.05f, 0.18f)
            edgeFadePaint.shader = LinearGradient(
                viewportLeft, centerY, viewportRight, centerY,
                intArrayOf(
                    AndroidColor.argb(0, 255, 255, 255),
                    AndroidColor.argb(255, 255, 255, 255),
                    AndroidColor.argb(255, 255, 255, 255),
                    AndroidColor.argb(0, 255, 255, 255)
                ),
                floatArrayOf(0f, fadeFraction, 1f - fadeFraction, 1f),
                Shader.TileMode.CLAMP
            )
            nc.drawRect(viewportLeft, 0f, viewportRight, h, edgeFadePaint)

            nc.restoreToCount(layerId)
        }
    }
}

private fun sanitizeHudCaptionText(raw: String): String {
    return raw
        .replace(Regex("```[\\s\\S]*?```"), " ")
        .replace(Regex("[#*_`>]"), " ")
        .replace('\n', ' ')
        .replace(Regex("\\s+"), " ")
        .trim()
}

private fun splitIntoHudPhrases(text: String): List<String> {
    if (text.length <= 90) return listOf(text)

    val sentences = text
        .split(Regex("(?<=[।.!?])\\s+"))
        .map { it.trim() }
        .filter { it.isNotBlank() }

    val result = mutableListOf<String>()
    val maxChars = 88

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
        sizeSp >= 14.6f -> "Large"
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
                    text = "HOLOGRAPHIC FLOATING CAPTIONS",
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
            text = "Floats clean, shadow-free holographic Bangla & English text straight across above the Iron Man logo whenever JARVIS speaks.",
            style = MaterialTheme.typography.bodySmall.copy(color = palette.textSecondary)
        )

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Floating Holographic Text (${if (enabled) "ON" else "OFF"})",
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
                text = "Small  ↔  Large",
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
                    "Mark-LVII Holographic HUD online. All systems nominal, Sir."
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
                text = "Test Floating Holographic Text",
                color = if (enabled) palette.primaryBright else palette.textSecondary,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
