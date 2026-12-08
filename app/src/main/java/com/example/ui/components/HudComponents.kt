package com.example.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.SystemTelemetry
import com.example.core.livesoul.LiveSoulStatus
import com.example.core.livesoul.LiveSoulUiState
import com.example.data.GroundingCitation
import com.example.ui.theme.BilingualSansFamily
import com.example.ui.theme.JarvisThemeModel
import com.example.ui.theme.LocalJarvisPalette
import com.example.ui.theme.OrbitronFamily
import com.example.ui.theme.RajdhaniFamily
import com.example.viewmodel.PendingConfirmation
import com.example.viewmodel.ReactorState
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun HudBackgroundContainer(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = LocalJarvisPalette.current
    val model = palette.model
    val ambientTransition = rememberInfiniteTransition(label = "hud_bg_ambient")
    val ambientPhase by ambientTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "bg_phase"
    )
    val matrixBgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.CENTER
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        palette.bgCenter,
                        palette.bgMid,
                        palette.bgDeep
                    ),
                    radius = 1250f
                )
            )
            .drawBehind {
                // Subtle tactical HUD grid synced to active model palette
                val step = 42.dp.toPx()
                val gridColor = palette.primary.copy(alpha = 0.048f)
                var x = 0f
                while (x <= size.width) {
                    drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                    x += step
                }
                var y = 0f
                while (y <= size.height) {
                    drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    y += step
                }

                // Subtle side rail accents synced to active model palette
                val railColor = palette.primary.copy(alpha = 0.16f)
                drawLine(railColor, Offset(12.dp.toPx(), 72.dp.toPx()), Offset(12.dp.toPx(), size.height - 96.dp.toPx()), 1.5f)
                drawLine(railColor, Offset(size.width - 12.dp.toPx(), 72.dp.toPx()), Offset(size.width - 12.dp.toPx(), size.height - 96.dp.toPx()), 1.5f)

                // Model-specific subtle ambient background particles
                when (model) {
                    JarvisThemeModel.STEALTH_SHADOW -> {
                        matrixBgPaint.textSize = 10.dp.toPx()
                        matrixBgPaint.color = palette.primary.toArgb()
                        drawIntoCanvas { canvas ->
                            val native = canvas.nativeCanvas
                            val colXs = listOf(0.06f, 0.14f, 0.86f, 0.94f)
                            colXs.forEachIndexed { idx, xFrac ->
                                val px = size.width * xFrac
                                val shift = (ambientPhase * (1f + (idx % 2) * 0.4f) + idx * 0.23f) % 1f
                                for (row in 0 until 10) {
                                    val py = ((shift + row * 0.10f) % 1f) * size.height
                                    matrixBgPaint.alpha = (28 + (row % 3) * 14).coerceIn(18, 72)
                                    val glyph = if ((idx + row) % 2 == 0) "0" else "1"
                                    native.drawText(glyph, px, py, matrixBgPaint)
                                }
                            }
                        }
                    }
                    JarvisThemeModel.AERO_GLOW -> {
                        for (i in 0 until 12) {
                            val bx = size.width * (0.08f + ((i * 37) % 84) / 100f)
                            val by = size.height * (1f - ((ambientPhase + i * 0.11f) % 1f))
                            val br = (2.2f + (i % 4) * 1.4f).dp.toPx()
                            val bTint = if (i % 2 == 0) palette.primaryBright else palette.accentBright
                            drawCircle(color = bTint.copy(alpha = 0.12f), radius = br, center = Offset(bx, by))
                            drawCircle(color = Color.White.copy(alpha = 0.22f), radius = br, center = Offset(bx, by), style = Stroke(width = 0.7.dp.toPx()))
                        }
                    }
                    else -> Unit
                }
            },
        content = content
    )
}

@Composable
fun HudGlassCard(
    modifier: Modifier = Modifier,
    accentGold: Boolean = false,
    contentPadding: Dp = 14.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalJarvisPalette.current
    val borderColor = if (accentGold) palette.borderAccent else palette.borderPrimary
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = palette.glassSurface,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            content = content
        )
    }
}

@Composable
fun HudTelemetryHeader(
    telemetry: SystemTelemetry,
    reactorState: ReactorState,
    activeTaskLabel: String,
    modifier: Modifier = Modifier
) {
    val palette = LocalJarvisPalette.current
    val statusText = when (reactorState) {
        ReactorState.LISTENING -> stringResource(R.string.hud_status_listening)
        ReactorState.THINKING -> stringResource(R.string.hud_status_thinking)
        ReactorState.SPEAKING -> stringResource(R.string.hud_status_speaking)
        ReactorState.WAKE_STANDBY -> "WAKE ARMED"
        ReactorState.IDLE -> stringResource(R.string.hud_status_active)
    }
    val statusColor = when (reactorState) {
        ReactorState.LISTENING -> palette.primary
        ReactorState.THINKING -> palette.accentBright
        ReactorState.SPEAKING -> palette.statusActive
        ReactorState.WAKE_STANDBY -> palette.primaryBright
        ReactorState.IDLE -> palette.accent
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Top Brand & Active Status Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.hud_title),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = OrbitronFamily,
                    letterSpacing = 2.sp,
                    color = palette.primary
                )
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = OrbitronFamily,
                        letterSpacing = 1.5.sp,
                        color = statusColor
                    )
                )
            }
        }

        // Chamfered Telemetry Plate
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .drawBehind {
                    val chamfer = 14.dp.toPx()
                    val path = Path().apply {
                        moveTo(0f, 0f)
                        lineTo(size.width, 0f)
                        lineTo(size.width, size.height - chamfer)
                        lineTo(size.width - chamfer, size.height)
                        lineTo(chamfer, size.height)
                        lineTo(0f, size.height - chamfer)
                        close()
                    }
                    drawPath(path, color = palette.panelDark.copy(alpha = 0.85f))
                    drawPath(
                        path,
                        color = palette.primary.copy(alpha = 0.45f),
                        style = Stroke(width = 1.2.dp.toPx())
                    )
                }
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TelemetryChip(
                        icon = if (telemetry.isCharging) Icons.Default.BatteryChargingFull else Icons.Default.BatteryStd,
                        label = "BAT: ${telemetry.batteryPercent}%",
                        tint = if (telemetry.batteryPercent > 20) palette.primary else Color(0xFFFF4D6D),
                        textColor = palette.textPrimary
                    )
                    TelemetryChip(
                        icon = Icons.Default.Memory,
                        label = String.format(Locale.US, "RAM: %.1f/%.0fGB", telemetry.ramUsedGb, telemetry.ramTotalGb),
                        tint = palette.primaryBright,
                        textColor = palette.textPrimary
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TelemetryChip(
                        icon = Icons.Default.Bolt,
                        label = "CPU: ${telemetry.cpuStatus} | ${String.format(Locale.US, "%.0fGB FREE", telemetry.storageFreeGb)}",
                        tint = palette.accent,
                        textColor = palette.textPrimary
                    )
                    TelemetryChip(
                        icon = Icons.Default.Wifi,
                        label = telemetry.networkLabel,
                        tint = palette.statusActive,
                        textColor = palette.textPrimary
                    )
                }
            }
        }

        // Compact Left-Corner Digital Clock + Right-Aligned System Status Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, start = 16.dp, end = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = palette.panelDark.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.48f)),
                modifier = Modifier.testTag("hud_corner_clock")
            ) {
                Text(
                    text = telemetry.clockTime,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = OrbitronFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.primaryBright,
                        letterSpacing = 1.5.sp
                    ),
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                )
            }

            Spacer(Modifier.width(8.dp))

            Text(
                text = activeTaskLabel,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = palette.textMuted,
                    fontSize = 10.sp,
                    letterSpacing = 0.8.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun TelemetryChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    textColor: Color
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(13.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = RajdhaniFamily,
                fontWeight = FontWeight.Bold,
                color = textColor
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun EnergyOrbMiniGauge(
    progress: Float,
    modifier: Modifier = Modifier
) {
    val palette = LocalJarvisPalette.current
    val model = palette.model
    val transition = rememberInfiniteTransition(label = "energy_orb")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 8000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_spin"
    )
    Box(
        modifier = modifier.size(72.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val r = size.minDimension / 2f

            // Outer dark HUD track & primary segmented arc
            drawArc(
                color = palette.panelDark.copy(alpha = 0.92f),
                startAngle = 140f,
                sweepAngle = 260f,
                useCenter = false,
                topLeft = Offset(3.dp.toPx(), 3.dp.toPx()),
                size = Size(size.width - 6.dp.toPx(), size.height - 6.dp.toPx()),
                style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Butt)
            )
            drawArc(
                color = palette.primary.copy(alpha = 0.86f),
                startAngle = 145f,
                sweepAngle = 225f * progress.coerceIn(0.35f, 1f),
                useCenter = false,
                topLeft = Offset(3.dp.toPx(), 3.dp.toPx()),
                size = Size(size.width - 6.dp.toPx(), size.height - 6.dp.toPx()),
                style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
            )

            // Glossy orb core aura for female & cosmic models
            if (model == JarvisThemeModel.FRIDAY_ROSE || model == JarvisThemeModel.AERO_GLOW || model == JarvisThemeModel.NOVA_VIOLET || model == JarvisThemeModel.AURORA_PEARL) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            palette.plasmaCore.copy(alpha = 0.35f),
                            palette.primary.copy(alpha = 0.30f),
                            palette.bgDeep.copy(alpha = 0.55f)
                        ),
                        center = Offset(cx, cy),
                        radius = r * 0.55f
                    ),
                    radius = r * 0.55f,
                    center = Offset(cx, cy)
                )
            }

            // Inner accent micro-ring
            drawCircle(
                color = palette.accent.copy(alpha = 0.78f),
                radius = r * 0.56f,
                center = Offset(cx, cy),
                style = Stroke(width = 1.4.dp.toPx())
            )

            // Swirling energy sparks / glossy mini bubbles inside the left dial
            for (i in 0 until 7) {
                val a = (i * 51.4f + spin) * (PI / 180.0)
                val dist = r * (0.20f + (i % 3) * 0.11f)
                val px = cx + (cos(a) * dist).toFloat()
                val py = cy + (sin(a) * dist).toFloat()
                val sparkR = if (i % 3 == 0) 2.2.dp.toPx() else 1.2.dp.toPx()
                val sparkColor = if (i % 2 == 0) palette.accentBright else palette.primaryBright
                drawCircle(
                    color = sparkColor,
                    radius = sparkR,
                    center = Offset(px, py)
                )
                if (model == JarvisThemeModel.AERO_GLOW && i % 2 == 0) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.85f),
                        radius = sparkR * 0.4f,
                        center = Offset(px - sparkR * 0.3f, py - sparkR * 0.3f)
                    )
                }
            }
        }
    }
}

@Composable
fun BatteryBoltMiniGauge(
    batteryPercent: Int,
    modifier: Modifier = Modifier
) {
    val palette = LocalJarvisPalette.current
    val progress = (batteryPercent / 100f).coerceIn(0.05f, 1f)
    Box(
        modifier = modifier.size(78.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f - 2.dp.toPx()
            val ringR = size.minDimension * 0.39f
            val topLeft = Offset(cx - ringR, cy - ringR)
            val arcSize = Size(ringR * 2f, ringR * 2f)

            // Dark notched track
            drawArc(
                color = palette.panelDark.copy(alpha = 0.92f),
                startAngle = 128f,
                sweepAngle = 284f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round)
            )
            // Crisp dual-tone battery sweep synced to active theme model
            drawArc(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        palette.primary,
                        palette.primaryBright,
                        palette.accentBright,
                        palette.accent,
                        palette.primary
                    ),
                    center = Offset(cx, cy)
                ),
                startAngle = 128f,
                sweepAngle = 284f * progress,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round)
            )
            // Fine inner tick marks around dial
            val ticks = 22
            for (i in 0..ticks) {
                val deg = 132f + (i.toFloat() / ticks) * 276f
                val rad = deg * (PI / 180.0)
                val p1 = Offset(cx + (cos(rad) * (ringR - 7.dp.toPx())).toFloat(), cy + (sin(rad) * (ringR - 7.dp.toPx())).toFloat())
                val p2 = Offset(cx + (cos(rad) * (ringR - 3.5.dp.toPx())).toFloat(), cy + (sin(rad) * (ringR - 3.5.dp.toPx())).toFloat())
                drawLine(
                    color = if (deg > 270f) palette.accent.copy(alpha = 0.70f) else palette.primary.copy(alpha = 0.52f),
                    start = p1,
                    end = p2,
                    strokeWidth = 1.dp.toPx()
                )
            }
            // Top accent pointer triangle
            val tipY = cy - ringR + 5.dp.toPx()
            val pointer = Path().apply {
                moveTo(cx, tipY)
                lineTo(cx - 2.5.dp.toPx(), tipY + 6.dp.toPx())
                lineTo(cx + 2.5.dp.toPx(), tipY + 6.dp.toPx())
                close()
            }
            drawPath(pointer, color = palette.accentBright)

            // Dark circular badge nested at bottom notch for lightning bolt
            val badgeCenter = Offset(cx, cy + ringR * 0.85f)
            drawCircle(color = palette.panelDark, radius = 12.dp.toPx(), center = badgeCenter)
            drawCircle(
                color = palette.primary.copy(alpha = 0.35f),
                radius = 12.dp.toPx(),
                center = badgeCenter,
                style = Stroke(width = 1.dp.toPx())
            )
        }

        Text(
            text = "$batteryPercent%",
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = RajdhaniFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = palette.textPrimary
            ),
            modifier = Modifier.padding(bottom = 8.dp)
        )

        Icon(
            imageVector = Icons.Default.Bolt,
            contentDescription = "Battery level $batteryPercent percent",
            tint = palette.accentBright,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 3.dp)
                .size(15.dp)
        )
    }
}

@Composable
fun VoiceMicGoldButton(
    liveSoulState: LiveSoulUiState,
    audioLevel: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalJarvisPalette.current
    val isLive = liveSoulState.isActive
    val status = liveSoulState.status
    val isConnecting = isLive && status == LiveSoulStatus.CONNECTING
    val isListening = isLive && status == LiveSoulStatus.LISTENING
    val isSpeaking = isLive && status == LiveSoulStatus.SPEAKING
    val isPaused = isLive && status == LiveSoulStatus.PAUSED
    val isPulsing = isListening || isSpeaking || isConnecting

    val transition = rememberInfiniteTransition(label = "voice_gold_btn")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isSpeaking) 950 else 1350, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "listen_ripple"
    )

    val glowColor = when {
        isSpeaking -> palette.accentBright
        isListening -> palette.statusActive
        isConnecting -> palette.primaryBright
        isPaused -> palette.textMuted
        else -> palette.primary
    }

    val titleLabel = when {
        isConnecting -> "SYNCING..."
        isSpeaking -> "SPEAKING"
        isListening -> "LIVE"
        isPaused -> "PAUSED"
        else -> "LIVE SOUL"
    }

    val subtitleLabel = when {
        isConnecting -> "Connecting..."
        isSpeaking -> "Tap Pause"
        isListening -> "Listening"
        isPaused -> "Tap Resume"
        else -> "Tap to Talk"
    }

    val titleFontSize = when {
        titleLabel.length <= 4 -> 11.sp
        titleLabel.length <= 6 -> 9.5.sp
        else -> 8.2.sp
    }

    val reactiveBoost = if (isPulsing) audioLevel.coerceIn(0f, 1f) else 0f

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        // Left flanking subtle HUD accent hairline
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .padding(end = 12.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color.Transparent,
                            (if (isPulsing) glowColor else palette.primary).copy(alpha = if (isPaused) 0.16f else 0.42f)
                        )
                    )
                )
        )

        // Single Merged Silent LIVE SOUL Double-Bezel Metallic Circular Toggle synced to active theme
        Box(
            modifier = Modifier
                .size(82.dp)
                .clip(CircleShape)
                .testTag("voice_mic_button")
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val center = Offset(cx, cy)
                val r = size.minDimension / 2f

                if (isPulsing) {
                    val rippleR = r * (0.86f + pulse * 0.14f)
                    drawCircle(
                        color = glowColor.copy(alpha = ((1f - pulse) * 0.58f + reactiveBoost * 0.28f).coerceIn(0f, 0.92f)),
                        radius = rippleR,
                        center = center,
                        style = Stroke(width = 2.4.dp.toPx())
                    )
                    val secondPulse = (pulse + 0.5f) % 1f
                    drawCircle(
                        color = glowColor.copy(alpha = ((1f - secondPulse) * 0.36f).coerceIn(0f, 0.55f)),
                        radius = r * (0.86f + secondPulse * 0.14f),
                        center = center,
                        style = Stroke(width = 1.4.dp.toPx())
                    )
                }

                // 1. Outer thin metallic hairline rim (dimmed when paused)
                val rimAlpha = if (isPaused) 0.38f else 1f
                drawCircle(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            palette.chassisDark.copy(alpha = rimAlpha),
                            (if (isPulsing) glowColor else palette.chassisLight).copy(alpha = rimAlpha),
                            palette.chassisMid.copy(alpha = rimAlpha),
                            palette.chassisSpec.copy(alpha = rimAlpha),
                            palette.chassisDark.copy(alpha = rimAlpha)
                        ),
                        center = center
                    ),
                    radius = r - 1.2.dp.toPx(),
                    center = center,
                    style = Stroke(width = 1.3.dp.toPx())
                )

                // 2. Dark recessed channel between outer and inner bezels
                drawCircle(
                    color = palette.panelDark,
                    radius = r - 3.2.dp.toPx(),
                    center = center,
                    style = Stroke(width = 2.6.dp.toPx())
                )

                // 3. Sleek 3D Brushed Metallic Inner Bezel Ring
                drawCircle(
                    brush = Brush.sweepGradient(
                        colors = if (isPaused) {
                            listOf(
                                palette.chassisDark.copy(alpha = 0.55f),
                                palette.panelDark,
                                palette.chassisMid.copy(alpha = 0.45f),
                                palette.chassisDark.copy(alpha = 0.55f)
                            )
                        } else {
                            listOf(
                                palette.chassisSpec,
                                palette.chassisMid,
                                palette.chassisDark,
                                palette.chassisLight,
                                palette.chassisSpec,
                                palette.chassisMid,
                                palette.chassisDark,
                                palette.chassisSpec
                            )
                        },
                        center = center
                    ),
                    radius = r - 6.0.dp.toPx(),
                    center = center,
                    style = Stroke(width = 3.6.dp.toPx())
                )

                // 4. Crisp inner dark groove
                drawCircle(
                    color = if (isPulsing) glowColor.copy(alpha = 0.55f) else palette.bgDeep,
                    radius = r - 8.2.dp.toPx(),
                    center = center,
                    style = Stroke(width = 1.0.dp.toPx())
                )

                // 5. Glossy Radial Glass Dome Interior
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = when {
                            isPulsing -> listOf(
                                glowColor.copy(alpha = (0.34f + reactiveBoost * 0.22f).coerceIn(0.28f, 0.62f)),
                                palette.bgCenter,
                                palette.bgDeep
                            )
                            isPaused -> listOf(
                                palette.panelDark.copy(alpha = 0.85f),
                                palette.bgDeep,
                                palette.bgDeep
                            )
                            else -> listOf(
                                palette.glassElevated,
                                palette.bgCenter,
                                palette.bgDeep
                            )
                        },
                        center = Offset(cx, cy - r * 0.14f),
                        radius = r * 0.92f
                    ),
                    radius = r - 8.6.dp.toPx(),
                    center = center
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(horizontal = 7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(5.5.dp)
                        .clip(CircleShape)
                        .background(if (isPaused) palette.textMuted.copy(alpha = 0.55f) else glowColor)
                )
                Spacer(Modifier.height(2.5.dp))
                Text(
                    text = titleLabel,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = OrbitronFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = titleFontSize,
                        lineHeight = 11.sp,
                        letterSpacing = 0.3.sp,
                        color = when {
                            isPulsing -> glowColor
                            isPaused -> palette.textMuted
                            else -> palette.textPrimary
                        },
                        textAlign = TextAlign.Center
                    ),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(1.5.dp))
                Text(
                    text = subtitleLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = BilingualSansFamily,
                        fontSize = 7.4.sp,
                        lineHeight = 9.5.sp,
                        color = if (isPaused) palette.textMuted else palette.textSecondary,
                        textAlign = TextAlign.Center
                    ),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Right flanking subtle HUD accent hairline
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .padding(start = 12.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            (if (isPulsing) glowColor else palette.primary).copy(alpha = if (isPaused) 0.16f else 0.42f),
                            Color.Transparent
                        )
                    )
                )
        )
    }
}

@Composable
fun CitationChipRow(
    citations: List<GroundingCitation>,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (citations.isEmpty()) return
    val palette = LocalJarvisPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        citations.take(6).forEach { citation ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = palette.panelDark,
                border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.45f)),
                modifier = Modifier.clickable { onOpenUrl(citation.url) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Link,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = citation.title.take(28),
                        style = MaterialTheme.typography.labelSmall.copy(color = palette.primaryBright),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun ConfirmActionDialog(
    pending: PendingConfirmation,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val palette = LocalJarvisPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.panelDark,
        titleContentColor = palette.accentBright,
        textContentColor = palette.textPrimary,
        icon = {
            Icon(
                imageVector = Icons.Default.Security,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = pending.title,
                    style = MaterialTheme.typography.headlineMedium.copy(color = palette.accentBright)
                )
                Text(
                    text = "MODULE: ${pending.moduleTag}",
                    style = MaterialTheme.typography.labelSmall.copy(color = palette.primary)
                )
            }
        },
        text = {
            Text(
                text = pending.description,
                style = MaterialTheme.typography.bodyMedium.copy(color = palette.textPrimary)
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.bgDeep
                ),
                modifier = Modifier.testTag("confirm_execute_button")
            ) {
                Text(
                    text = stringResource(R.string.confirm_proceed),
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.6f)),
                modifier = Modifier.testTag("confirm_cancel_button")
            ) {
                Text(
                    text = stringResource(R.string.confirm_cancel),
                    color = palette.primaryBright
                )
            }
        }
    )
}
