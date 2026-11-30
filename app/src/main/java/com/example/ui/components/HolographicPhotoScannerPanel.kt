package com.example.ui.components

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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.ArcCyanGlow
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudCrimsonAlert
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudPanelDark
import com.example.ui.theme.HudTextMuted
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.OrbitronFamily
import com.example.viewmodel.HologramScannerUiState
import kotlinx.coroutines.delay

/**
 * Iron Man-style Holographic Photo Projection Screen & Gemini Vision Telemetry Panel.
 * Features glowing cyan-and-gold corner brackets, hologram grid & scanlines, upward projector
 * light beam, animated vertical laser scan sweep, voice-reactive pulse, and follow-up Q&A.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HolographicPhotoScannerPanel(
    state: HologramScannerUiState,
    isSpeaking: Boolean,
    audioLevel: Float,
    isBanglaPreferred: Boolean,
    onPickGallery: () -> Unit,
    onCaptureCamera: () -> Unit,
    onAskFollowUp: (String) -> Unit,
    onStartVoiceFollowUp: () -> Unit,
    onSpeakSummary: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    var copiedNotice by remember { mutableStateOf(false) }
    var followUpInput by remember { mutableStateOf("") }

    LaunchedEffect(copiedNotice) {
        if (copiedNotice) {
            delay(2_200L)
            copiedNotice = false
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "holo_scanner_anim")

    // Vertical laser scanning bar sweep (0 -> 1 -> 0 across the projected photo)
    val laserProgress by infiniteTransition.animateFloat(
        initialValue = 0.04f,
        targetValue = 0.96f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "holo_laser_sweep"
    )

    // Subtle idle holographic shimmer
    val holoBreath by infiniteTransition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "holo_breath"
    )

    // Real-time voice-reactive hologram pulse while JARVIS reads the summary aloud
    val voicePulse by animateFloatAsState(
        targetValue = if (isSpeaking) (0.28f + audioLevel * 0.72f).coerceIn(0.25f, 1f) else 0f,
        animationSpec = tween(durationMillis = 90),
        label = "holo_voice_pulse"
    )

    val beamGlowIntensity = (0.48f * holoBreath + voicePulse * 0.48f).coerceIn(0.35f, 1f)

    HudGlassCard(
        modifier = modifier.testTag("holographic_photo_scanner_panel"),
        accentGold = state.isScanning || isSpeaking,
        contentPadding = 12.dp
    ) {
        // 1. Hologram Projector Header Bar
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
                    imageVector = Icons.Default.ViewInAr,
                    contentDescription = null,
                    tint = ArcCyanBright,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(Modifier.width(7.dp))
                Column {
                    Text(
                        text = "HOLOGRAPHIC PHOTO SCANNER",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = OrbitronFamily,
                            color = ArcCyanBright,
                            fontSize = 11.5.sp
                        )
                    )
                    if (state.imageName.isNotBlank()) {
                        Text(
                            text = state.imageName,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                color = HudTextSecondary
                            ),
                            maxLines = 1
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onPickGallery,
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("holo_rescan_gallery_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoLibrary,
                        contentDescription = "Project new photo from gallery",
                        tint = ArcCyan,
                        modifier = Modifier.size(17.dp)
                    )
                }
                IconButton(
                    onClick = onCaptureCamera,
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("holo_rescan_camera_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.CameraAlt,
                        contentDescription = "Capture new photo with camera",
                        tint = JarvisGoldBright,
                        modifier = Modifier.size(17.dp)
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("holo_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Holographic Scanner",
                        tint = HudTextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 2. Iron Man Holographic Projection Screen + Base Light Beam
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(248.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                ArcCyan.copy(alpha = 0.14f + voicePulse * 0.12f),
                                Color(0xFF041424),
                                HudDeepSpace
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                // Projected Photo Bitmap
                state.bitmap?.let { bmp ->
                    val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = "Holographic projected photo for Gemini Vision analysis",
                        contentScale = ContentScale.Fit,
                        alpha = (0.90f + voicePulse * 0.10f).coerceAtMost(1f),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(10.dp)
                            .clip(RoundedCornerShape(8.dp))
                    )
                } ?: run {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(
                            color = ArcCyan,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(30.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = state.scanStageLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                color = ArcCyanBright
                            )
                        )
                    }
                }

                // Hologram Overlay Canvas: Cyan-Gold Corner Brackets + Grid + Scanlines + Vertical Laser Sweep
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height

                    // Subtle translucent hologram wash (pulses gently when JARVIS speaks)
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                ArcCyan.copy(alpha = 0.08f + voicePulse * 0.08f),
                                Color.Transparent,
                                ArcCyan.copy(alpha = 0.14f + voicePulse * 0.10f)
                            )
                        )
                    )

                    // Subtle translucent holographic micro-grid
                    val gridStep = 28.dp.toPx()
                    var gx = gridStep
                    while (gx < w) {
                        drawLine(
                            color = ArcCyan.copy(alpha = 0.08f + voicePulse * 0.05f),
                            start = Offset(gx, 0f),
                            end = Offset(gx, h),
                            strokeWidth = 0.7.dp.toPx()
                        )
                        gx += gridStep
                    }
                    var gy = gridStep
                    while (gy < h) {
                        drawLine(
                            color = ArcCyan.copy(alpha = 0.07f + voicePulse * 0.04f),
                            start = Offset(0f, gy),
                            end = Offset(w, gy),
                            strokeWidth = 0.7.dp.toPx()
                        )
                        gy += gridStep
                    }

                    // Fine horizontal hologram scanlines
                    val scanlineStep = 4.dp.toPx()
                    var sy = 0f
                    while (sy < h) {
                        drawLine(
                            color = Color(0xFF66F2FF).copy(alpha = 0.055f),
                            start = Offset(0f, sy),
                            end = Offset(w, sy),
                            strokeWidth = 0.8.dp.toPx()
                        )
                        sy += scanlineStep
                    }

                    // Animated vertical laser scanning bar sweeping across the image while analyzing
                    if (state.isScanning) {
                        val laserX = w * laserProgress
                        val trailHalfWidth = 34.dp.toPx()

                        // Wide glowing cyan-gold laser energy field
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    ArcCyan.copy(alpha = 0.28f),
                                    JarvisGoldBright.copy(alpha = 0.42f),
                                    ArcCyan.copy(alpha = 0.28f),
                                    Color.Transparent
                                ),
                                startX = (laserX - trailHalfWidth).coerceAtLeast(0f),
                                endX = (laserX + trailHalfWidth).coerceAtMost(w)
                            ),
                            topLeft = Offset((laserX - trailHalfWidth).coerceAtLeast(0f), 0f),
                            size = androidx.compose.ui.geometry.Size(
                                width = (trailHalfWidth * 2f).coerceAtMost(w),
                                height = h
                            )
                        )

                        // Core white-cyan razor laser beam
                        drawLine(
                            color = Color(0xFFEFFFFF),
                            start = Offset(laserX, 6.dp.toPx()),
                            end = Offset(laserX, h - 6.dp.toPx()),
                            strokeWidth = 2.4.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        // Gold laser emitter nodes at top & bottom of the vertical beam
                        drawCircle(
                            color = JarvisGoldBright,
                            radius = 4.dp.toPx(),
                            center = Offset(laserX, 8.dp.toPx())
                        )
                        drawCircle(
                            color = JarvisGoldBright,
                            radius = 4.dp.toPx(),
                            center = Offset(laserX, h - 8.dp.toPx())
                        )
                    }

                    // Outer subtle hologram frame line
                    val inset = 5.dp.toPx()
                    drawRect(
                        color = ArcCyan.copy(alpha = 0.35f + voicePulse * 0.30f),
                        topLeft = Offset(inset, inset),
                        size = androidx.compose.ui.geometry.Size(w - inset * 2, h - inset * 2),
                        style = Stroke(width = 1.dp.toPx())
                    )

                    // Glowing Cyan-and-Gold Corner Brackets (Iron Man HUD Reticle)
                    val bLen = 24.dp.toPx()
                    val innerInset = 10.dp.toPx()
                    val cyanGlow = ArcCyanBright.copy(alpha = (0.72f + voicePulse * 0.28f).coerceAtMost(1f))
                    val goldAccent = JarvisGoldBright.copy(alpha = 0.92f)

                    fun drawCorner(cx: Float, cy: Float, dx: Float, dy: Float) {
                        // Outer cyan glow bracket
                        val outerPath = Path().apply {
                            moveTo(cx + dx * bLen, cy)
                            lineTo(cx, cy)
                            lineTo(cx, cy + dy * bLen)
                        }
                        drawPath(
                            path = outerPath,
                            color = ArcCyanGlow.copy(alpha = 0.35f + voicePulse * 0.25f),
                            style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Square)
                        )
                        drawPath(
                            path = outerPath,
                            color = cyanGlow,
                            style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Square)
                        )
                        // Inner precision gold bracket accent
                        val innerPath = Path().apply {
                            moveTo(cx + dx * (bLen * 0.62f), cy + dy * 4.5.dp.toPx())
                            lineTo(cx + dx * 4.5.dp.toPx(), cy + dy * 4.5.dp.toPx())
                            lineTo(cx + dx * 4.5.dp.toPx(), cy + dy * (bLen * 0.62f))
                        }
                        drawPath(
                            path = innerPath,
                            color = goldAccent,
                            style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Square)
                        )
                    }

                    drawCorner(innerInset, innerInset, 1f, 1f)
                    drawCorner(w - innerInset, innerInset, -1f, 1f)
                    drawCorner(innerInset, h - innerInset, 1f, -1f)
                    drawCorner(w - innerInset, h - innerInset, -1f, -1f)
                }

                // Floating Top-Right Hologram Status Badge
                val badgeColor = when {
                    state.isScanning -> JarvisGoldBright
                    state.errorMessage != null -> HudCrimsonAlert
                    isSpeaking -> ArcCyanBright
                    else -> HudEmerald
                }
                val badgeLabel = when {
                    state.isScanning -> "LASER SCANNING"
                    state.errorMessage != null -> "SCAN FAULT"
                    isSpeaking -> "VOICE SYNC PULSE"
                    else -> "HOLOGRAM LOCKED"
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = HudDeepSpace.copy(alpha = 0.82f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.85f)),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(14.dp)
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            color = badgeColor,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            // Glowing Base Projector Light Beam & Emitter Pad
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
            ) {
                val w = size.width
                val h = size.height
                val topLeftX = w * 0.12f
                val topRightX = w * 0.88f
                val padLeftX = w * 0.32f
                val padRightX = w * 0.68f

                // Upward trapezoidal holographic projector beam
                val beamPath = Path().apply {
                    moveTo(topLeftX, 0f)
                    lineTo(topRightX, 0f)
                    lineTo(padRightX, h - 4.dp.toPx())
                    lineTo(padLeftX, h - 4.dp.toPx())
                    close()
                }
                drawPath(
                    path = beamPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            ArcCyan.copy(alpha = 0.04f),
                            ArcCyan.copy(alpha = 0.24f * beamGlowIntensity),
                            ArcCyanBright.copy(alpha = 0.56f * beamGlowIntensity)
                        )
                    )
                )

                // Projector emitter glowing cyan core bar + gold flanks
                val emitterY = h - 3.dp.toPx()
                drawLine(
                    color = ArcCyanBright.copy(alpha = 0.92f * beamGlowIntensity),
                    start = Offset(padLeftX, emitterY),
                    end = Offset(padRightX, emitterY),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = JarvisGoldBright.copy(alpha = 0.85f),
                    start = Offset(padLeftX - 18.dp.toPx(), emitterY),
                    end = Offset(padLeftX - 4.dp.toPx(), emitterY),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = JarvisGoldBright.copy(alpha = 0.85f),
                    start = Offset(padRightX + 4.dp.toPx(), emitterY),
                    end = Offset(padRightX + 18.dp.toPx(), emitterY),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        // 3. Structured "Hologram Telemetry & Analysis" Card Beneath Projected Image
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = HudDeepSpace.copy(alpha = 0.92f),
            border = BorderStroke(1.dp, if (state.analysis != null) ArcCyan.copy(alpha = 0.65f) else HudBorderCyan),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("hologram_telemetry_analysis_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "HOLOGRAM TELEMETRY & ANALYSIS",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = OrbitronFamily,
                            color = JarvisGoldBright,
                            fontSize = 10.5.sp
                        )
                    )
                    state.analysis?.let { result ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            IconButton(
                                onClick = { onSpeakSummary(result.voiceSummary) },
                                modifier = Modifier
                                    .size(30.dp)
                                    .testTag("speak_hologram_summary_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.VolumeUp,
                                    contentDescription = "Speak hologram analysis summary",
                                    tint = ArcCyanBright,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (copiedNotice) HudEmerald.copy(alpha = 0.2f) else ArcCyan.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, if (copiedNotice) HudEmerald else ArcCyan),
                                modifier = Modifier
                                    .testTag("copy_hologram_details_button")
                                    .clickable {
                                        clipboard.setText(AnnotatedString(result.fullFormattedReport))
                                        copiedNotice = true
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (copiedNotice) Icons.Default.Check else Icons.Default.ContentCopy,
                                        contentDescription = "Copy Details",
                                        tint = if (copiedNotice) HudEmerald else ArcCyanBright,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = if (copiedNotice) "Copied" else "Copy Details",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = if (copiedNotice) HudEmerald else ArcCyanBright,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                }
                            }
                        }
                    }
                }

                when {
                    state.isScanning -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 4.dp)
                        ) {
                            CircularProgressIndicator(
                                color = ArcCyan,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = state.scanStageLabel,
                                style = MaterialTheme.typography.bodySmall.copy(color = ArcCyanBright)
                            )
                        }
                    }

                    state.errorMessage != null -> {
                        Text(
                            text = state.errorMessage,
                            style = MaterialTheme.typography.bodySmall.copy(color = HudCrimsonAlert)
                        )
                    }

                    state.analysis != null -> {
                        val analysis = state.analysis

                        Text(
                            text = analysis.title,
                            style = MaterialTheme.typography.titleMedium.copy(
                                color = HudTextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        )

                        // Detected Objects Chips
                        if (analysis.detectedObjects.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                analysis.detectedObjects.take(8).forEach { obj ->
                                    Surface(
                                        shape = RoundedCornerShape(7.dp),
                                        color = HudPanelDark,
                                        border = BorderStroke(1.dp, HudBorderCyan)
                                    ) {
                                        Text(
                                            text = obj,
                                            style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright),
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // OCR / Extracted Text Box
                        if (analysis.extractedTextOcr.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = HudPanelDark.copy(alpha = 0.85f),
                                border = BorderStroke(1.dp, JarvisGold.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    Text(
                                        text = "VISIBLE TEXT / OCR",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = JarvisGoldBright,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = analysis.extractedTextOcr,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = JetBrainsMonoFamily,
                                            color = HudTextPrimary
                                        )
                                    )
                                }
                            }
                        }

                        // Explanation / Diagram Breakdown
                        Text(
                            text = analysis.explanation,
                            style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary)
                        )

                        // Step-by-Step Insights / Instructions
                        if (analysis.stepByStepInsights.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = if (isBanglaPreferred) "ধাপে ধাপে নির্দেশনা ও তথ্য:" else "STEP-BY-STEP INSIGHTS:",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = ArcCyanBright,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                                analysis.stepByStepInsights.forEachIndexed { idx, step ->
                                    Text(
                                        text = "${idx + 1}. $step",
                                        style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary)
                                    )
                                }
                            }
                        }

                        // Follow-Up Hologram Q&A Thread
                        if (state.followUps.isNotEmpty()) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(top = 4.dp)
                            ) {
                                Text(
                                    text = "HOLOGRAM FOLLOW-UP Q&A",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = JarvisGoldBright,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                                state.followUps.takeLast(4).forEach { turn ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = HudPanelDark,
                                        border = BorderStroke(1.dp, HudBorderCyan),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Text(
                                                text = "Q: ${turn.question}",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    color = ArcCyanBright,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            )
                                            Text(
                                                text = turn.answer,
                                                style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (state.isAnsweringFollowUp) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = JarvisGold,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Analyzing follow-up on projected hologram...",
                                    style = MaterialTheme.typography.labelSmall.copy(color = JarvisGoldBright)
                                )
                            }
                        }

                        // Quick Bilingual Follow-Up Prompt Chips
                        val quickFollowUps = if (isBanglaPreferred) {
                            listOf(
                                "এই ছবির লেখাটা বাংলায় বুঝিয়ে দাও",
                                "এটা কীভাবে ব্যবহার করবো?",
                                "মূল বিষয়গুলো ৩ পয়েন্টে বলো"
                            )
                        } else {
                            listOf(
                                "Explain the text in this photo",
                                "How do I use this step-by-step?",
                                "এই ছবির লেখাটা বাংলায় বুঝিয়ে দাও"
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            quickFollowUps.forEach { q ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = HudPanelDark,
                                    border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.55f)),
                                    modifier = Modifier.clickable(enabled = !state.isAnsweringFollowUp) {
                                        onAskFollowUp(q)
                                    }
                                ) {
                                    Text(
                                        text = q,
                                        style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright),
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }

                        // Interactive Voice + Text Follow-Up Bar
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = JarvisGold,
                                modifier = Modifier
                                    .size(44.dp)
                                    .testTag("hologram_voice_followup_button")
                                    .clickable(enabled = !state.isAnsweringFollowUp) {
                                        onStartVoiceFollowUp()
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Mic,
                                        contentDescription = "Ask follow-up question by voice",
                                        tint = HudDeepSpace,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = followUpInput,
                                onValueChange = { followUpInput = it },
                                placeholder = {
                                    Text(
                                        text = if (isBanglaPreferred) "এই ছবি নিয়ে প্রশ্ন করুন..." else "Ask about this hologram...",
                                        style = MaterialTheme.typography.bodySmall.copy(color = HudTextMuted),
                                        maxLines = 1
                                    )
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = ArcCyan,
                                    unfocusedBorderColor = HudBorderCyan,
                                    focusedTextColor = HudTextPrimary,
                                    unfocusedTextColor = HudTextPrimary,
                                    cursorColor = JarvisGold
                                ),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(
                                    onSend = {
                                        if (followUpInput.isNotBlank() && !state.isAnsweringFollowUp) {
                                            onAskFollowUp(followUpInput)
                                            followUpInput = ""
                                        }
                                    }
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("hologram_followup_input")
                            )

                            Button(
                                onClick = {
                                    if (followUpInput.isNotBlank()) {
                                        onAskFollowUp(followUpInput)
                                        followUpInput = ""
                                    }
                                },
                                enabled = followUpInput.isNotBlank() && !state.isAnsweringFollowUp,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ArcCyan,
                                    contentColor = HudDeepSpace
                                ),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                                modifier = Modifier
                                    .height(44.dp)
                                    .testTag("hologram_followup_send_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Send hologram follow-up",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
