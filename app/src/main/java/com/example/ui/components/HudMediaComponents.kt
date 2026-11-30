package com.example.ui.components

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.accessibility.AccessibilityShieldUiState
import com.example.core.media.LocalAudioLibrary
import com.example.core.media.MiniPlayerUiState
import com.example.data.AssistantSettings
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudBorderGold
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
import com.example.viewmodel.CommunicationPermissionsState
import com.example.viewmodel.HudVolumeFeedback
import java.util.Locale

/**
 * Brief glowing HUD volume bar displayed whenever JARVIS adjusts or mutes media volume by voice.
 */
@Composable
fun HudVolumeFeedbackBar(
    feedback: HudVolumeFeedback,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = if (feedback.isMuted) JarvisGoldBright else ArcCyanBright
    val fraction = (feedback.percent / 100f).coerceIn(0f, 1f)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = HudPanelDark.copy(alpha = 0.94f),
        border = BorderStroke(1.5.dp, accent.copy(alpha = 0.85f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .testTag("hud_volume_feedback_bar")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            accent.copy(alpha = 0.16f),
                            Color.Transparent,
                            JarvisGold.copy(alpha = 0.08f)
                        )
                    )
                )
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (feedback.isMuted) {
                            Icons.AutoMirrored.Filled.VolumeOff
                        } else {
                            Icons.AutoMirrored.Filled.VolumeUp
                        },
                        contentDescription = feedback.label,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = feedback.label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = HudTextPrimary,
                            fontWeight = FontWeight.SemiBold
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (feedback.isMuted) "MUTE" else "${feedback.percent}%",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = OrbitronFamily,
                        color = accent,
                        fontWeight = FontWeight.Bold
                    )
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("dismiss_volume_feedback_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Dismiss volume bar",
                        tint = HudTextMuted,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            Spacer(Modifier.height(5.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(HudDeepSpace)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(ArcCyan, accent, JarvisGoldBright)
                            )
                        )
                )
            }
        }
    }
}

/**
 * Sleek Holographic Now-Playing Mini-Player Bar rendered on the main JARVIS HUD
 * when Built-in JARVIS Mini-Player mode is playing offline device audio.
 */
@Composable
fun HolographicMiniPlayerBar(
    state: MiniPlayerUiState,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val track = state.currentTrack ?: return
    val duration = state.durationMs.coerceAtLeast(1L)
    val clampedPos = state.positionMs.coerceIn(0L, duration)

    val infiniteTransition = rememberInfiniteTransition(label = "mini_player_eq")
    val barPulse1 by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(420, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "eq_bar_1"
    )
    val barPulse2 by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 0.20f,
        animationSpec = infiniteRepeatable(
            animation = tween(560, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "eq_bar_2"
    )
    val barPulse3 by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.90f,
        animationSpec = infiniteRepeatable(
            animation = tween(360, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "eq_bar_3"
    )

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = HudPanelDark.copy(alpha = 0.95f),
        border = BorderStroke(1.5.dp, if (state.isPlaying) ArcCyan else HudBorderGold),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .testTag("holographic_mini_player_bar")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            ArcCyan.copy(alpha = 0.14f),
                            HudDeepSpace.copy(alpha = 0.65f),
                            JarvisGold.copy(alpha = 0.12f)
                        )
                    )
                )
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = ArcCyan.copy(alpha = 0.18f),
                        border = BorderStroke(1.dp, ArcCyanBright),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (state.isPlaying) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(2.5.dp),
                                    verticalAlignment = Alignment.Bottom,
                                    modifier = Modifier.height(16.dp)
                                ) {
                                    listOf(barPulse1, barPulse2, barPulse3).forEach { level ->
                                        Box(
                                            modifier = Modifier
                                                .width(3.dp)
                                                .height((16f * level).dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(ArcCyanBright)
                                        )
                                    }
                                }
                            } else {
                                Icon(
                                    imageVector = Icons.Default.MusicNote,
                                    contentDescription = "Local audio paused",
                                    tint = JarvisGoldBright,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.width(10.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "NOW PLAYING // MINI-PLAYER",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = OrbitronFamily,
                                    color = ArcCyanBright,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                            if (state.queueSize > 1) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "${state.queueIndex + 1}/${state.queueSize}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        color = JarvisGoldBright,
                                        fontSize = 9.5.sp
                                    )
                                )
                            }
                        }
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = HudTextPrimary,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = track.cleanArtist,
                            style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("mini_player_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close mini player",
                        tint = HudTextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            // Seek Slider & Elapsed / Total Duration
            Slider(
                value = clampedPos.toFloat(),
                onValueChange = { onSeek(it.toLong()) },
                valueRange = 0f..duration.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = JarvisGoldBright,
                    activeTrackColor = ArcCyanBright,
                    inactiveTrackColor = HudDeepSpace
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .testTag("mini_player_seek_slider")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = formatDurationMs(clampedPos),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        color = ArcCyanBright,
                        fontSize = 10.sp
                    )
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = onPrevious,
                        enabled = state.queueSize > 1,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("mini_player_prev_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipPrevious,
                            contentDescription = "Previous track",
                            tint = if (state.queueSize > 1) HudTextPrimary else HudTextMuted,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Surface(
                        shape = CircleShape,
                        color = if (state.isPlaying) JarvisGold else ArcCyan,
                        modifier = Modifier.size(48.dp)
                    ) {
                        IconButton(
                            onClick = onTogglePlayPause,
                            modifier = Modifier.testTag("mini_player_play_pause_button")
                        ) {
                            Icon(
                                imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (state.isPlaying) "Pause track" else "Play track",
                                tint = HudDeepSpace,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = onNext,
                        enabled = state.queueSize > 1,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("mini_player_next_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipNext,
                            contentDescription = "Next track",
                            tint = if (state.queueSize > 1) HudTextPrimary else HudTextMuted,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Text(
                    text = formatDurationMs(duration),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        color = HudTextSecondary,
                        fontSize = 10.sp
                    )
                )
            }
        }
    }
}

/**
 * Control Dashboard Settings card for Voice-Activated Music & Media Controller:
 * - Local Offline Audio Playback Mode selector (External Media Player [Default] vs Built-in JARVIS Mini-Player)
 * - Runtime Audio Library permission (`READ_MEDIA_AUDIO` on Android 13+, `READ_EXTERNAL_STORAGE` on Android <= 12)
 * - YouTube First-Video Auto-Play Accessibility status
 * - Bilingual Bangla & English voice command examples
 */
@Composable
fun MusicMediaSettingsCard(
    settings: AssistantSettings,
    commsState: CommunicationPermissionsState,
    accessibilityState: AccessibilityShieldUiState,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onPermissionsUpdated: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    val audioPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        onPermissionsUpdated()
    }

    val audioPermName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        "READ_MEDIA_AUDIO"
    } else {
        "READ_EXTERNAL_STORAGE"
    }
    val isBuiltInMode = settings.localAudioPlayerMode == "BUILTIN_HUD"

    HudGlassCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.LibraryMusic,
                    contentDescription = null,
                    tint = ArcCyanBright,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "MUSIC & MEDIA CONTROLLER",
                    style = MaterialTheme.typography.labelLarge.copy(color = ArcCyanBright)
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (commsState.hasAudioLibraryPermission) HudEmerald.copy(alpha = 0.2f) else JarvisGold.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, if (commsState.hasAudioLibraryPermission) HudEmerald else JarvisGold),
                modifier = Modifier.testTag("media_audio_permission_badge")
            ) {
                Text(
                    text = if (commsState.hasAudioLibraryPermission) "READY" else "SETUP",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = if (commsState.hasAudioLibraryPermission) HudEmerald else JarvisGoldBright,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "Voice-activated YouTube & Spotify playback with 8s Accessibility Auto-Play, offline MediaStore audio search, and universal Pause/Resume/Next/Previous/Volume controls.",
            style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
        )

        Spacer(Modifier.height(10.dp))
        Text(
            text = "LOCAL OFFLINE AUDIO PLAYBACK MODE",
            style = MaterialTheme.typography.labelMedium.copy(color = JarvisGoldBright)
        )
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = !isBuiltInMode,
                onClick = { onUpdateSettings { it.copy(localAudioPlayerMode = "EXTERNAL") } },
                label = { Text("External Player (Default)") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = ArcCyan.copy(alpha = 0.24f),
                    selectedLabelColor = ArcCyanBright
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("local_player_mode_external_chip")
            )
            FilterChip(
                selected = isBuiltInMode,
                onClick = { onUpdateSettings { it.copy(localAudioPlayerMode = "BUILTIN_HUD") } },
                label = { Text("JARVIS Mini-Player") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = JarvisGold.copy(alpha = 0.24f),
                    selectedLabelColor = JarvisGoldBright
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("local_player_mode_builtin_chip")
            )
        }

        Spacer(Modifier.height(8.dp))

        // Row 1: Local Audio Permission
        MediaPermissionStatusRow(
            icon = Icons.Default.AudioFile,
            label = "Offline Audio Library Access",
            detail = "$audioPermName for local phone song search",
            granted = commsState.hasAudioLibraryPermission,
            actionLabel = "Grant",
            testTag = "grant_audio_library_permission_button",
            onAction = { audioPermLauncher.launch(LocalAudioLibrary.requiredAudioPermission()) }
        )

        Spacer(Modifier.height(6.dp))

        // Row 2: YouTube Auto-Play Accessibility Status
        MediaPermissionStatusRow(
            icon = Icons.Default.SmartDisplay,
            label = "YouTube First-Video Auto-Play",
            detail = if (accessibilityState.isOperational) {
                "Accessibility ON • Auto-clicks first result if YouTube doesn't auto-start (8s one-shot gate)"
            } else {
                "Accessibility OFF • Opens YouTube search via MEDIA_PLAY_FROM_SEARCH"
            },
            granted = accessibilityState.isOperational,
            actionLabel = "Enable",
            testTag = "enable_youtube_autoplay_accessibility_button",
            onAction = onOpenAccessibilitySettings
        )

        if (!commsState.hasAudioLibraryPermission) {
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { audioPermLauncher.launch(LocalAudioLibrary.requiredAudioPermission()) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = ArcCyan,
                    contentColor = HudDeepSpace
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("grant_offline_audio_primary_button")
            ) {
                Icon(Icons.Default.AudioFile, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Text("Allow Offline Music Library Access", fontWeight = FontWeight.Bold)
            }
        }

        Spacer(Modifier.height(8.dp))
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = HudDeepSpace,
            border = BorderStroke(1.dp, HudBorderCyan),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "VOICE EXAMPLES (BN + EN):\n" +
                    "• YouTube/Spotify: \"ইউটিউবে অরিজিৎ সিং বাজাও\" • \"Play Arijit Singh on YouTube / Spotify\"\n" +
                    "• Offline Phone Audio: \"আমার ফোন থেকে [গান] বাজাও\" • \"Play local song [Name]\"\n" +
                    "• Controls: \"গানটা থামাও\" • \"পরের গান দাও\" • \"আগের গান দাও\" • \"সাউন্ড বাড়াও / কমাও / মিউট করো\"",
                style = MaterialTheme.typography.labelSmall.copy(color = HudTextPrimary),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
            )
        }
    }
}

@Composable
private fun MediaPermissionStatusRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    detail: String,
    granted: Boolean,
    actionLabel: String,
    testTag: String,
    onAction: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = HudDeepSpace,
        border = BorderStroke(1.dp, if (granted) HudEmerald.copy(alpha = 0.45f) else HudBorderCyan),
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
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (granted) HudEmerald else ArcCyanBright,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = HudTextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            if (granted) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Granted",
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
                    onClick = onAction,
                    border = BorderStroke(1.dp, JarvisGold),
                    modifier = Modifier.testTag(testTag)
                ) {
                    Text(actionLabel, color = JarvisGoldBright, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun formatDurationMs(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}
