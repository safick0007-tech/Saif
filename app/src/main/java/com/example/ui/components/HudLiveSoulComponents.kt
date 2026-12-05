package com.example.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Piano
import androidx.compose.material.icons.filled.SpatialAudioOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.core.livesoul.LiveSoulStatus
import com.example.core.livesoul.LiveSoulUiState
import com.example.core.voice.AssistantPersonality
import com.example.core.voice.GeminiStudioVoice
import com.example.data.AssistantSettings
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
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
import com.example.ui.theme.JarvisThemeModel
import com.example.ui.theme.LocalJarvisPalette
import com.example.ui.theme.OrbitronFamily
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Dedicated glowing circular "Live Soul Mode" trigger button placed right beside
 * the signature gold Voice Mic button on the JARVIS Home Screen HUD dock.
 */
@Composable
fun LiveSoulDockButton(
    state: LiveSoulUiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val active = state.isActive
    val transition = rememberInfiniteTransition(label = "live_soul_btn")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "soul_glow"
    )

    val ringColor = when {
        state.status == LiveSoulStatus.SPEAKING -> JarvisGoldBright
        state.status == LiveSoulStatus.LISTENING -> HudEmerald
        state.status == LiveSoulStatus.CONNECTING -> ArcCyanBright
        else -> ArcCyan
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .testTag("live_soul_toggle_button")
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier.size(56.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val baseR = size.minDimension * 0.42f
                val reactiveBoost = if (active) (state.outputAmplitude.coerceAtLeast(state.inputAmplitude) * 5.dp.toPx()) else 0f

                // Outer glowing soul aura
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            ringColor.copy(alpha = if (active) 0.42f + pulse * 0.18f else 0.16f + pulse * 0.08f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = size.minDimension * 0.52f + reactiveBoost
                    ),
                    radius = size.minDimension * 0.52f + reactiveBoost,
                    center = center
                )

                // Dark metallic center disc
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            if (active) ringColor.copy(alpha = 0.28f) else Color(0xFF0E293C),
                            HudDeepSpace
                        ),
                        center = center,
                        radius = baseR
                    ),
                    radius = baseR,
                    center = center
                )

                // Luminous cyan-gold gradient border ring
                drawCircle(
                    brush = Brush.sweepGradient(
                        colors = listOf(ringColor, JarvisGoldBright, ArcCyanBright, ringColor),
                        center = center
                    ),
                    radius = baseR,
                    center = center,
                    style = Stroke(width = if (active) 2.4.dp.toPx() else 1.6.dp.toPx())
                )
            }

            Icon(
                imageVector = Icons.Default.GraphicEq,
                contentDescription = if (active) "End Live Soul Mode" else "Start Live Soul Mode",
                tint = if (active) ringColor else ArcCyanBright,
                modifier = Modifier.size(23.dp)
            )
        }

        Spacer(Modifier.height(2.dp))
        Text(
            text = if (active) "SOUL ON" else "LIVE SOUL",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = OrbitronFamily,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (active) ringColor else JarvisGoldBright,
                letterSpacing = 0.6.sp
            ),
            maxLines = 1
        )
    }
}

/**
 * Active HUD Indicator & Controls shown while Gemini Live Soul Mode is streaming native audio:
 * - "LIVE SOUL ACTIVE • EMOTIONAL AUDIO" glowing badge
 * - Live Bangla/English rolling transcription line
 * - Low-volume Ambient Piano toggle for poetry/recitation
 * - One-tap "End Session" button
 */
@Composable
fun LiveSoulActiveBanner(
    state: LiveSoulUiState,
    onToggleAmbientPiano: (Boolean) -> Unit,
    onEndSession: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isPaused = state.status == LiveSoulStatus.PAUSED
    val accent = when {
        state.status == LiveSoulStatus.SPEAKING -> JarvisGoldBright
        state.isUserVoiceDetected -> HudEmerald
        state.isAwaitingReply -> JarvisGoldBright
        state.status == LiveSoulStatus.LISTENING -> ArcCyanBright
        state.status == LiveSoulStatus.CONNECTING -> ArcCyanBright
        state.status == LiveSoulStatus.PAUSED -> HudTextMuted
        else -> ArcCyan
    }
    val statusBadge = when {
        state.status == LiveSoulStatus.CONNECTING -> "সংযোগ হচ্ছে..."
        state.status == LiveSoulStatus.SPEAKING -> "বলছে..."
        state.isUserVoiceDetected -> "● শুনছি স্যার..."
        state.isAwaitingReply -> "⚡ উত্তর আসছে..."
        state.status == LiveSoulStatus.LISTENING -> "বলুন স্যার"
        state.status == LiveSoulStatus.PAUSED -> "PAUSED"
        else -> "ACTIVE"
    }
    val headerTitle = if (isPaused) {
        "LIVE SOUL PAUSED • MIC MUTED"
    } else if (state.isUserVoiceDetected) {
        "LIVE SOUL • শুনছি স্যার (VOICE LOCK)"
    } else if (state.isAwaitingReply) {
        "LIVE SOUL • ⚡ উত্তর আসছে..."
    } else {
        "LIVE SOUL ACTIVE • GEMINI LIVE"
    }
    val subtitleLine = if (isPaused) {
        "${state.voicePreset} • ${state.statusDetail.ifBlank { "Tap LIVE SOUL to resume" }}"
    } else {
        "${state.voicePreset} • $statusBadge • Interrupt anytime"
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = HudPanelDark.copy(alpha = 0.96f),
        border = BorderStroke(if (state.isUserVoiceDetected) 2.dp else 1.5.dp, accent),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .testTag("live_soul_active_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            accent.copy(alpha = if (isPaused) 0.08f else if (state.isUserVoiceDetected) 0.24f else 0.16f),
                            ArcCyan.copy(alpha = 0.06f),
                            JarvisGold.copy(alpha = 0.08f)
                        )
                    )
                )
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                    Spacer(Modifier.width(7.dp))
                    Column {
                        Text(
                            text = headerTitle,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = OrbitronFamily,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = accent
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = subtitleLine,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                color = HudTextSecondary
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (!isPaused && state.isLowBandwidthMode) {
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = JarvisGold.copy(alpha = 0.18f),
                        border = BorderStroke(1.dp, JarvisGoldBright.copy(alpha = 0.7f)),
                        modifier = Modifier.testTag("live_soul_turbo_badge")
                    ) {
                        Text(
                            text = "2G/3G TURBO",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = OrbitronFamily,
                                fontSize = 7.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = JarvisGoldBright
                            ),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                            maxLines = 1
                        )
                    }
                }
            }

            // Optional rolling native audio transcript preview
            val transcriptLine = when {
                state.liveJarvisTranscript.isNotBlank() -> "JARVIS: ${state.liveJarvisTranscript}"
                state.liveUserTranscript.isNotBlank() -> "YOU: ${state.liveUserTranscript}"
                else -> ""
            }
            if (transcriptLine.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = transcriptLine,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = HudTextPrimary,
                        fontSize = 11.5.sp
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(8.dp))

            // Quick Controls: Ambient Soft Piano Toggle + End Session Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (state.ambientPianoEnabled) JarvisGold.copy(alpha = 0.22f) else HudDeepSpace,
                    border = BorderStroke(
                        1.dp,
                        if (state.ambientPianoEnabled) JarvisGoldBright else HudBorderCyan
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("live_soul_piano_toggle")
                        .clickable { onToggleAmbientPiano(!state.ambientPianoEnabled) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Piano,
                            contentDescription = "Toggle ambient poetry piano",
                            tint = if (state.ambientPianoEnabled) JarvisGoldBright else ArcCyanBright,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (state.ambientPianoEnabled) "Piano: ON" else "Soft Piano",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = if (state.ambientPianoEnabled) JarvisGoldBright else HudTextPrimary,
                                fontWeight = FontWeight.SemiBold
                            ),
                            maxLines = 1
                        )
                    }
                }

                Button(
                    onClick = onEndSession,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HudCrimsonAlert,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("end_live_soul_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.CallEnd,
                        contentDescription = "End Live Soul session",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "End Session",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Control Dashboard Settings card for configuring Live Soul Mode (Gemini Live Native Audio):
 * - Voice preset selector (Charon / Fenrir / Puck)
 * - Default ambient soft piano toggle for poetry & soothing sessions
 * - Quick Launch Live Soul button
 */
@Composable
fun LiveSoulSettingsCard(
    settings: AssistantSettings,
    liveSoulState: LiveSoulUiState,
    voiceCalibrationState: com.example.core.livesoul.VoiceCalibrationUiState = com.example.core.livesoul.VoiceCalibrationUiState(),
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onStartLiveSoul: () -> Unit,
    onStopLiveSoul: () -> Unit,
    onCalibrateVoiceGate: () -> Unit = {},
    onToggleBackgroundWakeWord: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val activeModel = JarvisThemeModel.fromId(settings.selectedThemeModelId)
    val syncedVoiceName = JarvisThemeModel.resolveEffectiveGeminiVoice(settings)
    val activePersonality = AssistantPersonality.fromId(settings.assistantPersonality)
    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onStartLiveSoul()
    }
    val calibratePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onCalibrateVoiceGate()
    }
    fun launchBatteryOptimizationPrompt() {
        runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val alreadyIgnoring = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
            if (!alreadyIgnoring) {
                val batteryIntent = Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(batteryIntent)
            }
        }
    }
    val wakeWordPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micOk) {
            onToggleBackgroundWakeWord(true)
            launchBatteryOptimizationPrompt()
        }
    }

    HudGlassCard(accentGold = true) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.SpatialAudioOff,
                    contentDescription = null,
                    tint = JarvisGoldBright,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "LIVE SOUL (GEMINI 3.8 LIVE)",
                    style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright)
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (liveSoulState.isActive) HudEmerald.copy(alpha = 0.2f) else HudPanelDark,
                border = BorderStroke(1.dp, if (liveSoulState.isActive) HudEmerald else HudBorderCyan),
                modifier = Modifier.testTag("live_soul_settings_status_badge")
            ) {
                Text(
                    text = if (liveSoulState.isActive) "LIVE" else syncedVoiceName.uppercase(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = if (liveSoulState.isActive) HudEmerald else ArcCyanBright,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "Real-time bidirectional Gemini 3.8 Live WebSocket audio using your saved Gemini API Key (bypasses Groq). Automatically syncs with your active theme's voice, Bengali language, and personality with instant barge-in.",
            style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
        )

        Spacer(Modifier.height(10.dp))

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = HudDeepSpace,
            border = BorderStroke(1.dp, HudBorderCyan),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("live_soul_synced_voice_card")
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(
                    text = "SYNCED THEME VOICE: $syncedVoiceName (${activeModel.displayName})",
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = ArcCyanBright,
                        fontWeight = FontWeight.Bold
                    )
                )
                Text(
                    text = "${GeminiStudioVoice.descriptionFor(syncedVoiceName)} • Tone: ${activePersonality.displayName}",
                    style = MaterialTheme.typography.labelSmall.copy(color = HudTextMuted)
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Auto-Start Live Soul on App Open",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = HudTextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                )
                Text(
                    text = "Silently connects Gemini 3.8 Live on HUD open with a warm Bengali greeting, and auto-pauses when typing, switching tabs, or backgrounded",
                    style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                )
            }
            Switch(
                checked = settings.autoStartLiveSoulOnOpen,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(autoStartLiveSoulOnOpen = enabled) }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = HudDeepSpace,
                    checkedTrackColor = HudEmerald
                ),
                modifier = Modifier.testTag("auto_start_live_soul_switch")
            )
        }

        Spacer(Modifier.height(10.dp))

        // Background & Screen-Off "Hey Jarvis" Wake-Word Service Toggle + Battery Optimization Helper
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isIgnoringBatteryOpt = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = HudDeepSpace,
            border = BorderStroke(
                1.dp,
                if (settings.lockScreenListeningEnabled) HudEmerald.copy(alpha = 0.7f) else HudBorderCyan
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("background_wake_word_panel")
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Background 'Hey Jarvis' Wake-Word (Screen-Off)",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = HudTextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        )
                        Text(
                            text = "Silent listener wakes screen & morphs HUD into Holo-Canvas when you say \"Hey Jarvis\" or \"হে জার্ভিস\". Auto-pauses while Live Soul is active.",
                            style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Switch(
                        checked = settings.lockScreenListeningEnabled,
                        onCheckedChange = { enabled ->
                            if (!enabled) {
                                onToggleBackgroundWakeWord(false)
                            } else {
                                val missing = mutableListOf<String>()
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                                    missing.add(Manifest.permission.RECORD_AUDIO)
                                }
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    missing.add(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                if (missing.isNotEmpty()) {
                                    wakeWordPermLauncher.launch(missing.toTypedArray())
                                } else {
                                    onToggleBackgroundWakeWord(true)
                                    launchBatteryOptimizationPrompt()
                                }
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = HudDeepSpace,
                            checkedTrackColor = HudEmerald
                        ),
                        modifier = Modifier.testTag("background_wake_word_switch")
                    )
                }

                if (settings.lockScreenListeningEnabled && !isIgnoringBatteryOpt) {
                    OutlinedButton(
                        onClick = { launchBatteryOptimizationPrompt() },
                        border = BorderStroke(1.dp, JarvisGoldBright),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("battery_optimization_helper_button")
                    ) {
                        Text(
                            text = "Disable Battery Optimization (Recommended)",
                            color = JarvisGoldBright,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Soft Ambient Piano for Poetry",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = HudTextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                )
                Text(
                    text = "Plays gentle low-volume Rhodes chords that auto-duck while JARVIS speaks",
                    style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                )
            }
            Switch(
                checked = settings.liveSoulAmbientPiano,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(liveSoulAmbientPiano = enabled) }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = HudDeepSpace,
                    checkedTrackColor = JarvisGoldBright
                ),
                modifier = Modifier.testTag("live_soul_ambient_piano_settings_switch")
            )
        }

        Spacer(Modifier.height(10.dp))

        // Mic Noise Gate / Close-Voice Sensitivity Slider + 3s Calibration (default: 0f = OFF / Ultra-Sensitive)
        val gateVal = settings.liveSoulNoiseGateThreshold.coerceIn(0f, 0.15f)
        val sensitivityLabel = when {
            gateVal <= 0.002f -> "OFF (Ultra-Sensitive)"
            gateVal <= 0.038f -> "HIGH (Soft Voice)"
            gateVal <= 0.082f -> "MEDIUM (Balanced)"
            else -> "LOW (Strict Noise Block)"
        }
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = HudDeepSpace,
            border = BorderStroke(1.dp, HudBorderCyan),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("live_soul_noise_gate_panel")
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Mic Noise Gate / Voice Sensitivity",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = HudTextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                    Text(
                        text = sensitivityLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = if (gateVal <= 0.002f) HudEmerald else ArcCyanBright,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
                Text(
                    text = "Hardware NoiseSuppressor + AEC + AGC active. OFF (0) streams every word cleanly; raise only in very loud rooms.",
                    style = MaterialTheme.typography.labelSmall.copy(color = HudTextMuted)
                )

                // Quick presets: OFF (Ultra-Sensitive) / High / Medium / Low
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val presets = listOf(
                        Triple("OFF", 0f, gateVal <= 0.002f),
                        Triple("High", 0.025f, gateVal in 0.0021f..0.038f),
                        Triple("Medium", 0.055f, gateVal in 0.0381f..0.082f),
                        Triple("Low", 0.105f, gateVal > 0.082f)
                    )
                    presets.forEach { (label, thresh, selected) ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) ArcCyan.copy(alpha = 0.2f) else HudPanelDark,
                            border = BorderStroke(1.dp, if (selected) ArcCyanBright else HudBorderCyan),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("noise_gate_preset_${label.lowercase()}")
                                .clickable {
                                    onUpdateSettings { it.copy(liveSoulNoiseGateThreshold = thresh) }
                                }
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (selected) ArcCyanBright else HudTextSecondary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                ),
                                modifier = Modifier
                                    .padding(vertical = 6.dp)
                                    .fillMaxWidth(),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                }

                // Continuous Sensitivity Slider (Left = Strict Noise Gate, Right = OFF / Ultra-Sensitive)
                androidx.compose.material3.Slider(
                    value = (0.15f - gateVal).coerceIn(0f, 0.15f),
                    onValueChange = { inverted ->
                        val rawThreshold = (0.15f - inverted).coerceIn(0f, 0.15f)
                        val newThreshold = if (rawThreshold < 0.004f) 0f else rawThreshold
                        onUpdateSettings { it.copy(liveSoulNoiseGateThreshold = newThreshold) }
                    },
                    valueRange = 0f..0.15f,
                    colors = androidx.compose.material3.SliderDefaults.colors(
                        thumbColor = ArcCyanBright,
                        activeTrackColor = ArcCyan,
                        inactiveTrackColor = HudPanelDark
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("noise_gate_sensitivity_slider")
                )

                if (voiceCalibrationState.isCalibrating) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = voiceCalibrationState.phaseLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = JarvisGoldBright,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { voiceCalibrationState.progress },
                            color = ArcCyanBright,
                            trackColor = HudPanelDark,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                    }
                } else {
                    voiceCalibrationState.resultMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall.copy(color = HudEmerald)
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            val hasMic = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasMic) onCalibrateVoiceGate() else calibratePermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        border = BorderStroke(1.dp, ArcCyan),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("calibrate_voice_gate_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = ArcCyanBright,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Calibrate My Voice (3s)",
                            color = ArcCyanBright,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        if (liveSoulState.isActive) {
            OutlinedButton(
                onClick = onStopLiveSoul,
                border = BorderStroke(1.dp, HudCrimsonAlert),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_stop_live_soul_button")
            ) {
                Icon(Icons.Default.CallEnd, contentDescription = null, tint = HudCrimsonAlert, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("End Active Live Soul Session", color = HudCrimsonAlert, fontWeight = FontWeight.Bold)
            }
        } else {
            Button(
                onClick = {
                    val hasMic = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasMic) onStartLiveSoul() else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = ArcCyan,
                    contentColor = HudDeepSpace
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_start_live_soul_button")
            ) {
                Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Launch Live Soul ($syncedVoiceName)", fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * Cinema-grade Iron Man Mark-LVII "Listening Light Effect" rendered directly over the main HUD
 * Arc Reactor & 3D Holographic Face whenever Live Soul is active.
 *
 * Gives instant, unmistakable optical confirmation of every voice phase:
 * 1. Voice Locked (`isUserVoiceDetected`): Bright glowing emerald-cyan aura, 3 expanding acoustic
 *    sonar waves, and dual Iron Man helmet visor side-arcs pulsing live with user mic amplitude.
 * 2. Awaiting Reply (`isAwaitingReply`): High-speed rotating gold-cyan orbital energy arcs.
 * 3. JARVIS Speaking (`SPEAKING`): Luminous gold-cyan vocal light halo breathing with voice output.
 * 4. Ready Standby (`LISTENING` quiet): Soft breathing cyan perimeter visor light so the user knows
 *    the mic is hot and listening.
 */
@Composable
fun IronManListeningLightOverlay(
    state: LiveSoulUiState,
    modifier: Modifier = Modifier
) {
    if (!state.isActive || state.status == LiveSoulStatus.PAUSED) return

    val palette = LocalJarvisPalette.current
    val isVoiceLocked = state.isUserVoiceDetected && state.status == LiveSoulStatus.LISTENING
    val isAwaiting = state.isAwaitingReply && state.status == LiveSoulStatus.LISTENING && !isVoiceLocked
    val isSpeaking = state.status == LiveSoulStatus.SPEAKING
    val isConnecting = state.status == LiveSoulStatus.CONNECTING

    val smoothInput by animateFloatAsState(
        targetValue = if (isVoiceLocked) state.inputAmplitude.coerceIn(0.22f, 1f) else state.inputAmplitude.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 85),
        label = "ironman_input_amp"
    )
    val smoothOutput by animateFloatAsState(
        targetValue = if (isSpeaking) state.outputAmplitude.coerceIn(0.18f, 1f) else 0f,
        animationSpec = tween(durationMillis = 85),
        label = "ironman_output_amp"
    )

    val infinite = rememberInfiniteTransition(label = "ironman_listening_light")
    val sonarPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sonar_wave_phase"
    )
    val orbitalAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1350, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "reply_orbital_angle"
    )
    val breathe by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "standby_breathe"
    )
    val eqWavePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "eq_wave_phase"
    )

    val lightPrimary = when {
        isVoiceLocked -> HudEmerald
        isAwaiting -> JarvisGoldBright
        isSpeaking -> JarvisGoldBright
        else -> palette.primaryBright
    }
    val lightSecondary = when {
        isVoiceLocked -> palette.primaryBright
        isAwaiting -> palette.primaryBright
        isSpeaking -> palette.primaryBright
        else -> palette.primary
    }

    Box(modifier = modifier) {
        // Full-stage holographic Iron Man light aura & reactive visor arcs (pure visual, zero touch blocking)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height * 0.45f
            val baseR = (size.minDimension * 0.34f).coerceAtLeast(72.dp.toPx())

            when {
                isVoiceLocked -> {
                    val energy = smoothInput.coerceIn(0.25f, 1f)
                    // 1. Vibrant Iron Man radial hearing glow around the face / reactor
                    val haloRadius = baseR * (1.38f + energy * 0.28f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                HudEmerald.copy(alpha = 0.20f + energy * 0.16f),
                                lightSecondary.copy(alpha = 0.12f + energy * 0.10f),
                                Color.Transparent
                            ),
                            center = Offset(cx, cy),
                            radius = haloRadius
                        ),
                        radius = haloRadius,
                        center = Offset(cx, cy)
                    )

                    // 2. Three expanding Iron Man sonar shockwave rings
                    for (i in 0 until 3) {
                        val p = (sonarPhase + i / 3f) % 1f
                        val ringR = baseR * (0.72f + p * (0.78f + energy * 0.22f))
                        val alpha = (1f - p) * (0.52f + energy * 0.38f)
                        drawCircle(
                            color = (if (i % 2 == 0) HudEmerald else lightSecondary).copy(alpha = alpha.coerceIn(0f, 0.9f)),
                            radius = ringR,
                            center = Offset(cx, cy),
                            style = Stroke(width = (3.2f - p * 2.1f).dp.toPx())
                        )
                    }

                    // 3. Dual curved Iron Man Helmet Visor Acoustic Side-Arcs + Reactive Energy Ticks
                    val arcR = baseR * (1.10f + energy * 0.08f)
                    val arcTopLeft = Offset(cx - arcR, cy - arcR)
                    val arcSize = Size(arcR * 2f, arcR * 2f)
                    val arcStroke = (3.0f + energy * 2.6f).dp.toPx()

                    // Soft outer glow arcs
                    drawArc(
                        color = HudEmerald.copy(alpha = 0.28f + energy * 0.25f),
                        startAngle = 144f,
                        sweepAngle = 72f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = arcStroke * 2.6f, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = HudEmerald.copy(alpha = 0.28f + energy * 0.25f),
                        startAngle = -36f,
                        sweepAngle = 72f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = arcStroke * 2.6f, cap = StrokeCap.Round)
                    )
                    // Sharp luminous core arcs
                    drawArc(
                        color = HudEmerald.copy(alpha = 0.95f),
                        startAngle = 148f,
                        sweepAngle = 64f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = arcStroke, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = HudEmerald.copy(alpha = 0.95f),
                        startAngle = -32f,
                        sweepAngle = 64f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = arcStroke, cap = StrokeCap.Round)
                    )

                    // Acoustic laser ticks radiating out from both visor arcs
                    val tickAngles = listOf(-26f, -15f, -5f, 5f, 15f, 26f, 154f, 165f, 175f, 185f, 195f, 206f)
                    tickAngles.forEachIndexed { idx, deg ->
                        val rad = Math.toRadians(deg.toDouble())
                        val wave = 0.45f + 0.55f * sin(eqWavePhase + idx * 0.9f).let { (it + 1f) * 0.5f }
                        val tickLen = (6.dp.toPx() + energy * 18.dp.toPx() * wave)
                        val startX = cx + cos(rad).toFloat() * (arcR + 4.dp.toPx())
                        val startY = cy + sin(rad).toFloat() * (arcR + 4.dp.toPx())
                        val endX = cx + cos(rad).toFloat() * (arcR + 4.dp.toPx() + tickLen)
                        val endY = cy + sin(rad).toFloat() * (arcR + 4.dp.toPx() + tickLen)
                        drawLine(
                            color = (if (idx % 2 == 0) HudEmerald else lightSecondary).copy(alpha = 0.85f),
                            start = Offset(startX, startY),
                            end = Offset(endX, endY),
                            strokeWidth = 2.4.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }

                isAwaiting || isConnecting -> {
                    // Rapid gold-cyan neural lock-on orbital light sweep
                    val orbitR = baseR * 1.12f
                    val orbitTopLeft = Offset(cx - orbitR, cy - orbitR)
                    val orbitSize = Size(orbitR * 2f, orbitR * 2f)

                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                JarvisGoldBright.copy(alpha = 0.14f + breathe * 0.08f),
                                lightSecondary.copy(alpha = 0.08f),
                                Color.Transparent
                            ),
                            center = Offset(cx, cy),
                            radius = orbitR * 1.25f
                        ),
                        radius = orbitR * 1.25f,
                        center = Offset(cx, cy)
                    )
                    drawArc(
                        color = JarvisGoldBright.copy(alpha = 0.92f),
                        startAngle = orbitalAngle,
                        sweepAngle = 78f,
                        useCenter = false,
                        topLeft = orbitTopLeft,
                        size = orbitSize,
                        style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = lightSecondary.copy(alpha = 0.82f),
                        startAngle = orbitalAngle + 180f,
                        sweepAngle = 78f,
                        useCenter = false,
                        topLeft = orbitTopLeft,
                        size = orbitSize,
                        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                isSpeaking -> {
                    val energy = smoothOutput.coerceIn(0.2f, 1f)
                    val speakR = baseR * (1.22f + energy * 0.22f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                JarvisGoldBright.copy(alpha = 0.14f + energy * 0.15f),
                                palette.primaryBright.copy(alpha = 0.08f + energy * 0.08f),
                                Color.Transparent
                            ),
                            center = Offset(cx, cy),
                            radius = speakR
                        ),
                        radius = speakR,
                        center = Offset(cx, cy)
                    )
                    val arcR = baseR * (1.06f + energy * 0.06f)
                    val arcTopLeft = Offset(cx - arcR, cy - arcR)
                    val arcSize = Size(arcR * 2f, arcR * 2f)
                    drawArc(
                        color = JarvisGoldBright.copy(alpha = 0.55f + energy * 0.35f),
                        startAngle = 152f,
                        sweepAngle = 56f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = (2.2f + energy * 1.8f).dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = JarvisGoldBright.copy(alpha = 0.55f + energy * 0.35f),
                        startAngle = -28f,
                        sweepAngle = 56f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = (2.2f + energy * 1.8f).dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                else -> {
                    // Ready Standby: soft breathing cyan Iron Man visor rim so user knows mic is live & ready
                    val rimR = baseR * (1.08f + breathe * 0.03f)
                    val rimTopLeft = Offset(cx - rimR, cy - rimR)
                    val rimSize = Size(rimR * 2f, rimR * 2f)
                    val rimAlpha = 0.22f + breathe * 0.24f
                    drawArc(
                        color = palette.primaryBright.copy(alpha = rimAlpha),
                        startAngle = 154f,
                        sweepAngle = 52f,
                        useCenter = false,
                        topLeft = rimTopLeft,
                        size = rimSize,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = palette.primaryBright.copy(alpha = rimAlpha),
                        startAngle = -26f,
                        sweepAngle = 52f,
                        useCenter = false,
                        topLeft = rimTopLeft,
                        size = rimSize,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
        }

        // Sleek compact Iron Man Voice Status & 9-Bar Live Equalizer Pill anchored at bottom-center of stage
        val pillLabel = when {
            isVoiceLocked -> "শুনছি স্যার..."
            isAwaiting -> "⚡ উত্তর আসছে..."
            isSpeaking -> "জার্ভিস বলছে..."
            isConnecting -> "সংযোগ হচ্ছে..."
            else -> "বলুন স্যার..."
        }
        val activeEqLevel = when {
            isVoiceLocked -> smoothInput
            isSpeaking -> smoothOutput
            isAwaiting || isConnecting -> 0.35f + breathe * 0.25f
            else -> 0.10f + breathe * 0.12f
        }

        Surface(
            shape = RoundedCornerShape(999.dp),
            color = palette.panelDark.copy(alpha = 0.88f),
            border = BorderStroke(
                width = if (isVoiceLocked) 1.5.dp else 1.dp,
                color = lightPrimary.copy(alpha = if (isVoiceLocked) 0.95f else 0.58f)
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 4.dp)
                .testTag("ironman_listening_light_pill")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
            ) {
                // Pulsing Iron Man optical indicator dot
                Box(
                    modifier = Modifier
                        .size(if (isVoiceLocked) 8.dp else 6.5.dp)
                        .clip(CircleShape)
                        .background(lightPrimary.copy(alpha = if (isVoiceLocked) 1f else 0.65f + breathe * 0.35f))
                )

                // 9-bar live acoustic equalizer
                Canvas(
                    modifier = Modifier
                        .width(38.dp)
                        .height(14.dp)
                ) {
                    val bars = 9
                    val barW = 2.4.dp.toPx()
                    val gap = (size.width - bars * barW) / (bars - 1)
                    val maxH = size.height
                    val centerIdx = (bars - 1) / 2f
                    for (i in 0 until bars) {
                        val bell = 1f - (kotlin.math.abs(i - centerIdx) / (centerIdx + 0.8f)) * 0.45f
                        val osc = ((sin(eqWavePhase * 1.4f + i * 0.85f) + 1f) * 0.5f)
                        val barFrac = (0.18f + activeEqLevel * bell * (0.45f + 0.55f * osc)).coerceIn(0.16f, 1f)
                        val h = maxH * barFrac
                        val x = i * (barW + gap)
                        val y = (maxH - h) / 2f
                        drawRoundRect(
                            color = if (i % 2 == 0) lightPrimary else lightSecondary,
                            topLeft = Offset(x, y),
                            size = Size(barW, h),
                            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                        )
                    }
                }

                Text(
                    text = pillLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = lightPrimary
                    ),
                    maxLines = 1
                )
            }
        }
    }
}

