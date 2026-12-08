package com.example.ui.components

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraFront
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FaceRetouchingNatural
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.SentimentSatisfied
import androidx.compose.material.icons.filled.SentimentVeryDissatisfied
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.mood.DetectedMood
import com.example.core.mood.EmpatheticCheckInCard
import com.example.core.mood.MoodSensorUiState
import com.example.data.AssistantSettings
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudPanelDark
import com.example.ui.theme.HudTextMuted
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright
import com.example.ui.theme.OrbitronFamily

/**
 * Subtle HUD Telemetry Badge showing the Stealth Mood Sensor's live detected state:
 * e.g., "MOOD: CALM", "MOOD: LOW", "MOOD: HAPPY", "SOCIAL: STANDBY", "MOOD: NO FACE".
 */
@Composable
fun MoodTelemetryBadge(
    state: MoodSensorUiState,
    isGirlfriendMode: Boolean = false,
    onTapScanNow: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val accent = when {
        state.isPausedBySafety -> JarvisGold
        state.detectedMood == DetectedMood.HAPPY -> JarvisGoldBright
        state.detectedMood == DetectedMood.SAD_TIRED -> ArcCyanBright
        state.detectedMood == DetectedMood.SOCIAL_CONVERSATION -> JarvisGold
        state.detectedMood == DetectedMood.NEUTRAL_CALM -> HudEmerald
        else -> HudTextSecondary
    }
    val icon = when (state.detectedMood) {
        DetectedMood.HAPPY -> Icons.Default.SentimentSatisfied
        DetectedMood.SAD_TIRED -> Icons.Default.SentimentVeryDissatisfied
        DetectedMood.SOCIAL_CONVERSATION -> Icons.Default.RecordVoiceOver
        DetectedMood.NO_FACE -> Icons.Default.VisibilityOff
        else -> Icons.Default.Psychology
    }
    val labelText = when {
        state.isPausedBySafety && state.pauseReason.isNotBlank() ->
            "MOOD PAUSED • ${state.pauseReason.uppercase()}"
        state.isSamplingFrame -> "MOOD: SCANNING..."
        state.isAnalyzingVision -> "MOOD: ANALYZING..."
        else -> "${state.detectedMood.hudBadge}${if (isGirlfriendMode) " • GF ❤️" else ""}"
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.65f)),
        modifier = modifier
            .padding(horizontal = 16.dp)
            .then(
                if (onTapScanNow != null) {
                    Modifier.clickable(onClickLabel = "Scan mood now", onClick = onTapScanNow)
                } else {
                    Modifier
                }
            )
            .testTag("hud_mood_telemetry_badge")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (state.isSamplingFrame) HudEmerald else accent)
            )
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = icon,
                contentDescription = labelText,
                tint = accent,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = labelText,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = OrbitronFamily,
                    color = accent,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp
                )
            )
            if (onTapScanNow != null && !state.isSamplingFrame && !state.isAnalyzingVision) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "TAP TO SCAN",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = HudTextSecondary,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }
        }
    }
}

/**
 * Clean, glowing "Mood Sensor: ON / OFF" toggle card on the main JARVIS HUD Home Screen.
 */
@Composable
fun MoodSensorHomeToggleCard(
    state: MoodSensorUiState,
    settings: AssistantSettings,
    isBangla: Boolean,
    onToggleMoodSensor: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val isOn = settings.moodSensorEnabled
    val accent = when {
        !isOn -> ArcCyan
        state.isPausedBySafety -> JarvisGoldBright
        state.detectedMood == DetectedMood.HAPPY -> JarvisGoldBright
        state.detectedMood == DetectedMood.SOCIAL_CONVERSATION -> JarvisGold
        else -> HudEmerald
    }
    val subtitle = when {
        !isOn -> if (isBangla) {
            "বন্ধ আছে (গোপনীয়তা সুরক্ষিত) • প্রিভিউ ছাড়াই মুড ও সহানুভূতি সেন্সর চালু করুন"
        } else {
            "OFF (Privacy Default) • Preview-less empathy sensor (RAM only, zero storage)"
        }
        state.isPausedBySafety -> "Paused safely (${state.pauseReason}) • Camera released"
        state.detectedMood == DetectedMood.SOCIAL_CONVERSATION ->
            "Conversation detected — staying respectfully on standby"
        else -> state.statusDetail.ifBlank {
            "Active (${settings.moodSampleIntervalSec}s scan • Zero storage)"
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isOn) accent.copy(alpha = 0.13f) else HudPanelDark.copy(alpha = 0.88f),
        border = BorderStroke(
            width = if (isOn) 1.5.dp else 1.dp,
            color = if (isOn) accent else HudBorderCyan
        ),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .testTag("mood_sensor_home_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            accent.copy(alpha = if (isOn) 0.16f else 0.04f),
                            Color.Transparent,
                            accent.copy(alpha = if (isOn) 0.10f else 0.02f)
                        )
                    )
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    shape = CircleShape,
                    color = accent.copy(alpha = if (isOn) 0.22f else 0.10f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.7f)),
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Psychology,
                            contentDescription = "Stealth Mood Sensor status",
                            tint = accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isOn) "Mood Sensor: ON" else "Mood Sensor: OFF",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = OrbitronFamily,
                            color = if (isOn) accent else HudTextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.5.sp
                        )
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = if (isOn) HudTextPrimary else HudTextSecondary
                        ),
                        maxLines = 2
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = isOn,
                onCheckedChange = onToggleMoodSensor,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = HudDeepSpace,
                    checkedTrackColor = accent,
                    uncheckedThumbColor = HudTextSecondary,
                    uncheckedTrackColor = HudDeepSpace
                ),
                modifier = Modifier.testTag("mood_sensor_home_switch")
            )
        }
    }
}

/**
 * Proactive Empathetic Check-In Banner displayed on the HUD when JARVIS detects sadness,
 * stress, or fatigue — offering quick one-tap Bangla/English actions ("গান চালাও" / "আমি ঠিক আছি").
 */
@Composable
fun EmpatheticCheckInBanner(
    card: EmpatheticCheckInCard,
    isGirlfriendMode: Boolean = false,
    onStartLiveSoulWithMood: () -> Unit,
    onPlaySoothingMusic: () -> Unit,
    onImFine: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = HudPanelDark.copy(alpha = 0.95f),
        border = BorderStroke(1.5.dp, JarvisGoldBright),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .testTag("empathetic_checkin_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            JarvisGold.copy(alpha = 0.16f),
                            ArcCyan.copy(alpha = 0.10f)
                        )
                    )
                )
                .padding(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Favorite,
                    contentDescription = "Empathy Check-in",
                    tint = JarvisGoldBright,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        isGirlfriendMode && card.isBangla -> "GIRLFRIEND CARE // ভালোবাসার বার্তা ❤️"
                        isGirlfriendMode -> "GIRLFRIEND CARE CHECK-IN ❤️"
                        card.isBangla -> "JARVIS EMPATHY // সহানুভূতি বার্তা"
                        else -> "JARVIS EMPATHY CHECK-IN"
                    },
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = OrbitronFamily,
                        color = JarvisGoldBright,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.5.sp
                    )
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = card.message,
                style = MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary)
            )
            Spacer(Modifier.height(10.dp))

            // Prominent one-tap Live Soul emotional voice / singing companion launch
            Button(
                onClick = onStartLiveSoulWithMood,
                colors = ButtonDefaults.buttonColors(
                    containerColor = JarvisGoldBright,
                    contentColor = HudDeepSpace
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("empathy_start_live_soul_button")
            ) {
                Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = when {
                        isGirlfriendMode && card.isBangla -> "আমার সাথে কথা বলো / গান শোনো (Live Soul)"
                        isGirlfriendMode -> "Talk With Me / Hear a Song (Live Soul)"
                        card.isBangla -> "জার্ভিসের সাথে কথা বলো / গান শোনো (Start Live Soul)"
                        else -> "Talk with JARVIS / Hear a Song (Start Live Soul)"
                    },
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onPlaySoothingMusic,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ArcCyan,
                        contentColor = HudDeepSpace
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("empathy_play_music_button")
                ) {
                    Icon(Icons.Default.MusicNote, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (card.isBangla) "গান চালাও" else "Play Music",
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedButton(
                    onClick = onImFine,
                    border = BorderStroke(1.dp, JarvisGold),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("empathy_im_fine_button")
                ) {
                    Text(
                        text = if (card.isBangla) "আমি ঠিক আছি" else "I'm Fine",
                        color = JarvisGoldBright,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

/**
 * Control Dashboard Settings card for configuring the Stealth Mood & Empathy Sensor:
 * - ON/OFF toggle + Camera permission status
 * - Sampling interval selector (20s, 25s, 30s, 45s)
 * - Anti-spam empathetic check-in cooldown selector (5m, 10m, 15m, 30m)
 * - Transparent privacy disclosure about RAM-only processing and Android's green privacy dot.
 */
@Composable
fun MoodSensorSettingsCard(
    settings: AssistantSettings,
    moodState: MoodSensorUiState,
    onToggleMoodSensor: (Boolean) -> Unit,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onRefreshPermission: () -> Unit,
    onScanMoodNow: () -> Unit = {}
) {
    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        onRefreshPermission()
        if (granted) {
            onToggleMoodSensor(true)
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
                    imageVector = Icons.Default.Psychology,
                    contentDescription = null,
                    tint = JarvisGoldBright,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "STEALTH MOOD & EMPATHY SENSOR",
                    style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright)
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (settings.moodSensorEnabled) HudEmerald.copy(alpha = 0.2f) else HudPanelDark,
                border = BorderStroke(1.dp, if (settings.moodSensorEnabled) HudEmerald else HudBorderCyan),
                modifier = Modifier.testTag("mood_settings_status_badge")
            ) {
                Text(
                    text = if (settings.moodSensorEnabled) moodState.detectedMood.hudBadge else "OFF",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = if (settings.moodSensorEnabled) HudEmerald else HudTextMuted,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "Hybrid on-device ML Kit + RAM-only Gemini Vision + live conversation sentiment fusion. Detects smiles, fatigue, sadness & social context reliably even on slow networks.",
            style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
        )

        Spacer(Modifier.height(8.dp))

        // Main ON / OFF Switch
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Mood Sensor (${if (settings.moodSensorEnabled) "ON" else "OFF"})",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = HudTextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                )
                Text(
                    text = moodState.statusDetail.ifBlank { "Foreground-only • RAM-only analysis" },
                    style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright),
                    maxLines = 2
                )
            }
            Switch(
                checked = settings.moodSensorEnabled,
                onCheckedChange = { enable ->
                    if (enable && !moodState.hasCameraPermission) {
                        cameraPermLauncher.launch(Manifest.permission.CAMERA)
                    } else {
                        onToggleMoodSensor(enable)
                    }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = HudDeepSpace,
                    checkedTrackColor = HudEmerald
                ),
                modifier = Modifier.testTag("mood_sensor_settings_switch")
            )
        }

        Spacer(Modifier.height(8.dp))

        // Instant "Scan Mood Now" CTA Button (48dp accessible touch target)
        Button(
            onClick = {
                if (!moodState.hasCameraPermission) {
                    cameraPermLauncher.launch(Manifest.permission.CAMERA)
                } else {
                    onScanMoodNow()
                }
            },
            enabled = !moodState.isSamplingFrame && !moodState.isAnalyzingVision,
            colors = ButtonDefaults.buttonColors(
                containerColor = ArcCyan,
                contentColor = HudDeepSpace
            ),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("mood_scan_now_button")
        ) {
            Icon(
                imageVector = Icons.Default.FaceRetouchingNatural,
                contentDescription = "Scan mood now",
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = when {
                    moodState.isSamplingFrame -> "মুখ স্ক্যান করা হচ্ছে..."
                    moodState.isAnalyzingVision -> "মুড বিশ্লেষণ করা হচ্ছে..."
                    else -> "এখনই মুড স্ক্যান করুন (Scan Mood Now)"
                },
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(Modifier.height(8.dp))

        // Camera Permission Row
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = HudDeepSpace,
            border = BorderStroke(
                1.dp,
                if (moodState.hasCameraPermission) HudEmerald.copy(alpha = 0.45f) else HudBorderCyan
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.CameraFront,
                        contentDescription = null,
                        tint = if (moodState.hasCameraPermission) HudEmerald else ArcCyanBright,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Front Camera Sensor Access",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = HudTextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        )
                        Text(
                            text = "CAMERA permission • Zero disk writes (RAM-only analysis)",
                            style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                if (moodState.hasCameraPermission) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Camera permission granted",
                            tint = HudEmerald,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "OK",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = HudEmerald,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = { cameraPermLauncher.launch(Manifest.permission.CAMERA) },
                        border = BorderStroke(1.dp, JarvisGold),
                        modifier = Modifier.testTag("grant_mood_camera_permission_button")
                    ) {
                        Text("Grant", color = JarvisGoldBright, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Sampling Interval Selector (20-30s+ configurable)
        Text(
            text = "FRAME SAMPLING INTERVAL (${settings.moodSampleIntervalSec}s)",
            style = MaterialTheme.typography.labelMedium.copy(color = ArcCyanBright)
        )
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(20, 25, 30, 45).forEach { sec ->
                FilterChip(
                    selected = settings.moodSampleIntervalSec == sec,
                    onClick = { onUpdateSettings { it.copy(moodSampleIntervalSec = sec) } },
                    label = { Text("${sec}s") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ArcCyan.copy(alpha = 0.24f),
                        selectedLabelColor = ArcCyanBright
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mood_interval_${sec}s_chip")
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // Anti-Spam Cooldown Selector (default 10 minutes)
        Text(
            text = "EMPATHY CHECK-IN COOLDOWN (${settings.moodCheckInCooldownMin} MIN)",
            style = MaterialTheme.typography.labelMedium.copy(color = JarvisGoldBright)
        )
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(5, 10, 15, 30).forEach { min ->
                FilterChip(
                    selected = settings.moodCheckInCooldownMin == min,
                    onClick = { onUpdateSettings { it.copy(moodCheckInCooldownMin = min) } },
                    label = { Text("${min}m") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = JarvisGold.copy(alpha = 0.24f),
                        selectedLabelColor = JarvisGoldBright
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mood_cooldown_${min}m_chip")
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Mandatory Privacy & Green Privacy Dot Disclosure Note
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = HudDeepSpace,
            border = BorderStroke(1.dp, HudEmerald.copy(alpha = 0.45f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("mood_privacy_dot_notice")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Default.PrivacyTip,
                    contentDescription = "Privacy disclosure",
                    tint = HudEmerald,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "PRIVACY NOTICE: Frames are processed strictly in volatile RAM and discarded immediately after analysis — zero photos are ever saved to storage. Android's system green privacy dot will briefly appear in the status bar whenever the front camera sensor samples a frame.",
                    style = MaterialTheme.typography.labelSmall.copy(color = HudTextPrimary)
                )
            }
        }
    }
}

/**
 * Dedicated, prominent Girlfriend Mode (গার্লফ্রেন্ড মোড ❤️) control card:
 * - One-tap ON/OFF toggle that activates the deep loving Bengali/English Girlfriend mindset
 *   across Chat, Live Soul voice calls, and Mood Sensor empathy reactions.
 * - Automatically pairs a warm female Gemini voice ("Aoede") when switched ON.
 */
@Composable
fun GirlfriendModeSettingsCard(
    settings: AssistantSettings,
    onToggleGirlfriendMode: (Boolean) -> Unit,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit = {}
) {
    val isActive = settings.assistantPersonality == "GIRLFRIEND"
    val accent = if (isActive) JarvisGoldBright else ArcCyanBright
    val lesson = com.example.core.ai.GirlfriendSpokenEnglishCoach.lessonForLevel(settings.spokenEnglishLevel)
    val levelProgress = (settings.spokenEnglishTurnsInLevel.toFloat() /
        com.example.core.ai.GirlfriendSpokenEnglishCoach.TURNS_PER_LEVEL.toFloat()).coerceIn(0f, 1f)

    HudGlassCard(accentGold = isActive) {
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
                    imageVector = Icons.Default.Favorite,
                    contentDescription = "Girlfriend Mode",
                    tint = accent,
                    modifier = Modifier.size(21.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        text = "GIRLFRIEND MODE (গার্লফ্রেন্ড মোড ❤️)",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = OrbitronFamily,
                            color = accent,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Text(
                        text = if (isActive) "সক্রিয় • মিষ্টি গল্প + ভালোবেসে স্পোকেন ইংলিশ টিচার (Leda)"
                        else "বন্ধ আছে • চালু করলেই মিষ্টি কথা ও ভালোবেসে ইংরেজি শেখাবে",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = if (isActive) HudTextPrimary else HudTextSecondary
                        )
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = isActive,
                onCheckedChange = onToggleGirlfriendMode,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = HudDeepSpace,
                    checkedTrackColor = JarvisGoldBright,
                    uncheckedThumbColor = HudTextSecondary,
                    uncheckedTrackColor = HudDeepSpace
                ),
                modifier = Modifier.testTag("girlfriend_mode_settings_switch")
            )
        }

        Spacer(Modifier.height(8.dp))

        // Built-in Loving Bengali-to-English Spoken English Coach inside Girlfriend Mode (zero separate screen!)
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = HudDeepSpace,
            border = BorderStroke(
                1.dp,
                if (settings.girlfriendSpokenEnglishEnabled && isActive) JarvisGoldBright.copy(alpha = 0.7f) else HudBorderCyan
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "ভালোবেসে Spoken English শেখা (লেভেল ${lesson.level}/${com.example.core.ai.GirlfriendSpokenEnglishCoach.MAX_LEVEL})",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = JarvisGoldBright,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Text(
                            text = "${lesson.titleBn} • প্র্যাকটিস: ${settings.spokenEnglishMasteredCount} টি বাক্য",
                            style = MaterialTheme.typography.labelSmall.copy(color = HudTextPrimary)
                        )
                    }
                    Switch(
                        checked = settings.girlfriendSpokenEnglishEnabled,
                        onCheckedChange = { on ->
                            onUpdateSettings { it.copy(girlfriendSpokenEnglishEnabled = on) }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = HudDeepSpace,
                            checkedTrackColor = ArcCyanBright,
                            uncheckedThumbColor = HudTextSecondary,
                            uncheckedTrackColor = HudDeepSpace
                        ),
                        modifier = Modifier.testTag("girlfriend_spoken_english_switch")
                    )
                }

                if (settings.girlfriendSpokenEnglishEnabled) {
                    LinearProgressIndicator(
                        progress = { levelProgress.coerceAtLeast(0.08f) },
                        color = JarvisGoldBright,
                        trackColor = ArcCyan.copy(alpha = 0.18f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Text(
                        text = "• বাংলায় ভালোবাসার সাথে বুঝিয়ে ধাপে ধাপে শূন্য থেকে সাবলীল ইংরেজি বলা শেখাবে।\n• ভুল হলে মিষ্টি করে শুধরে দেবে এবং প্রতিটি লেভেল শেষ না হওয়া পর্যন্ত গাইড করবে।",
                        style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary)
                    )
                    if (settings.spokenEnglishLevel > 1 || settings.spokenEnglishTurnsInLevel > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            Text(
                                text = "লেভেল ১ থেকে আবার শুরু",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = ArcCyanBright,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                modifier = Modifier
                                    .testTag("spoken_english_reset_button")
                                    .clickable {
                                        onUpdateSettings {
                                            it.copy(
                                                spokenEnglishLevel = 1,
                                                spokenEnglishTurnsInLevel = 0
                                            )
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                Text(
                    text = "ভয়েস কমান্ড: \"গার্লফ্রেন্ড মোড ওপেন করো\" / \"আমাকে ইংরেজি শেখাও\" / \"পরের লেসন\"",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = ArcCyanBright,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }
        }
    }
}
