package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.core.voice.OwnerVoiceprintEngine
import com.example.data.AssistantSettings
import com.example.ui.theme.HudCrimsonAlert
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalJarvisPalette
import com.example.ui.theme.OrbitronFamily
import kotlin.math.roundToInt

/**
 * Dedicated Control Dashboard card for:
 * 1. On-Device Owner Voiceprint 3-Step Enrollment & Live Voice Test
 * 2. Owner Voice Lock Toggle (recognizes ONLY the owner's voice)
 * 3. YouTube / Phone Speaker Audio Shield (blocks YouTube songs/speech from phone speaker)
 * 4. Hands-Free Full Pilot Smooth Mic Guard (stops constant mic up/down flickering)
 */
@Composable
fun OwnerVoiceLockCard(
    settings: AssistantSettings,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onRecordVoiceSample: () -> Unit,
    onTestVoiceMatch: () -> Unit,
    onResetVoiceprint: () -> Unit
) {
    val palette = LocalJarvisPalette.current
    val context = LocalContext.current
    val enrollment by OwnerVoiceprintEngine.enrollmentState.collectAsState()
    var pendingActionAfterPerm by remember { mutableStateOf<String?>(null) }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            when (pendingActionAfterPerm) {
                "RECORD" -> onRecordVoiceSample()
                "TEST" -> onTestVoiceMatch()
            }
        }
        pendingActionAfterPerm = null
    }

    fun runWithMicPermission(actionTag: String, block: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            block()
        } else {
            pendingActionAfterPerm = actionTag
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val isBusy = enrollment.isRecordingSample || enrollment.isTestingVoice
    val isLockedAndArmed = enrollment.isEnrolled && settings.ownerVoiceLockEnabled
    val badgeColor = when {
        isLockedAndArmed -> HudEmerald
        enrollment.isEnrolled -> palette.primary
        else -> JarvisGold
    }
    val badgeLabel = when {
        isLockedAndArmed -> "LOCKED TO YOU"
        enrollment.isEnrolled -> "VOICE READY"
        else -> "SETUP NEEDED"
    }

    HudGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("owner_voice_lock_card"),
        accentGold = !isLockedAndArmed
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.VerifiedUser,
                        contentDescription = "Owner Voice Lock",
                        tint = badgeColor,
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = "OWNER VOICE LOCK & SHIELD",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = OrbitronFamily,
                                color = badgeColor,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Text(
                            text = "শুধু আপনার ভয়েস চিনবে • ইউটিউব, গান, টিভি ও বাতাস ব্লক করবে",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = palette.textSecondary
                            )
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.6f))
                ) {
                    Text(
                        text = badgeLabel,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor,
                            fontSize = 10.sp
                        )
                    )
                }
            }

            // 3-Step Biometric Enrollment Sub-panel
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = palette.glassElevated.copy(alpha = 0.6f),
                border = BorderStroke(1.dp, palette.borderPrimary.copy(alpha = 0.35f))
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 3 Step Progress Pills
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (step in 1..enrollment.requiredSamples) {
                            val completed = enrollment.isEnrolled || enrollment.recordedSamples >= step
                            val stepBg = if (completed) HudEmerald.copy(alpha = 0.18f) else palette.panelDark.copy(alpha = 0.65f)
                            val stepBorder = if (completed) HudEmerald.copy(alpha = 0.65f) else palette.borderPrimary.copy(alpha = 0.35f)
                            val stepColor = if (completed) HudEmerald else palette.textSecondary
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                color = stepBg,
                                border = BorderStroke(1.dp, stepBorder)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    if (completed) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = "Step $step done",
                                            tint = HudEmerald,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                    }
                                    Text(
                                        text = "ধাপ $step",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = stepColor,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                }
                            }
                        }
                    }

                    // Prompt Sentence to Read Aloud
                    if (enrollment.promptTextBn.isNotBlank()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = palette.panelDark.copy(alpha = 0.72f),
                            border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.25f))
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = if (enrollment.isEnrolled && !enrollment.isRecordingSample) {
                                        "আপনার কণ্ঠস্বর প্রোফাইল সংরক্ষিত আছে (100% On-Device)"
                                    } else {
                                        "নিচের বাক্যটি স্বাভাবিকভাবে বলুন:"
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = palette.textSecondary,
                                        fontSize = 11.sp
                                    )
                                )
                                Text(
                                    text = "“${enrollment.promptTextBn}”",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        color = palette.textPrimary,
                                        fontWeight = FontWeight.Medium
                                    )
                                )
                            }
                        }
                    }

                    // Live Mic Meter & Progress Bar while recording or testing
                    if (isBusy) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(HudCrimsonAlert)
                                    )
                                    Text(
                                        text = if (enrollment.isRecordingSample) "শুনছে... স্পষ্ট করে বলুন" else "ভয়েস ম্যাচ চেক চলছে...",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = HudCrimsonAlert,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                }
                                Text(
                                    text = "${(enrollment.recordingProgress * 100f).roundToInt()}%",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        color = palette.primary
                                    )
                                )
                            }
                            LinearProgressIndicator(
                                progress = { enrollment.recordingProgress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = palette.primary,
                                trackColor = palette.panelDark
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.GraphicEq,
                                    contentDescription = "Live mic level",
                                    tint = HudEmerald,
                                    modifier = Modifier.size(16.dp)
                                )
                                LinearProgressIndicator(
                                    progress = { enrollment.liveMicLevel.coerceIn(0f, 1f) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(4.dp)),
                                    color = HudEmerald,
                                    trackColor = palette.panelDark
                                )
                            }
                        }
                    }

                    // Status Feedback Message
                    if (!enrollment.statusMessage.isNullOrBlank()) {
                        val msgColor = when (enrollment.lastTestMatched) {
                            true -> HudEmerald
                            false -> JarvisGold
                            null -> if (enrollment.isEnrolled) HudEmerald else palette.primary
                        }
                        Text(
                            text = enrollment.statusMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = msgColor,
                                fontWeight = FontWeight.Medium
                            )
                        )
                    }

                    // Action Buttons Row (Record / Test / Reset)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { runWithMicPermission("RECORD", onRecordVoiceSample) },
                            enabled = !isBusy,
                            modifier = Modifier
                                .weight(1.35f)
                                .heightIn(min = 48.dp)
                                .testTag("owner_voice_record_button"),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (enrollment.isEnrolled) palette.primary.copy(alpha = 0.88f) else HudEmerald,
                                contentColor = HudDeepSpace
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (enrollment.isEnrolled) {
                                    "পুনরায় রেকর্ড"
                                } else {
                                    "রেকর্ড (${enrollment.recordedSamples + 1}/${enrollment.requiredSamples})"
                                },
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold
                                ),
                                maxLines = 1
                            )
                        }

                        if (enrollment.isEnrolled) {
                            OutlinedButton(
                                onClick = { runWithMicPermission("TEST", onTestVoiceMatch) },
                                enabled = !isBusy,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("owner_voice_test_button"),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                border = BorderStroke(1.dp, palette.primary.copy(alpha = 0.7f))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.GraphicEq,
                                    contentDescription = null,
                                    tint = palette.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "টেস্ট",
                                    color = palette.primary,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    maxLines = 1
                                )
                            }
                        }

                        if (enrollment.isEnrolled || enrollment.recordedSamples > 0) {
                            OutlinedButton(
                                onClick = onResetVoiceprint,
                                enabled = !isBusy,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("owner_voice_reset_button"),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                border = BorderStroke(1.dp, HudCrimsonAlert.copy(alpha = 0.55f))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Reset Voiceprint",
                                    tint = HudCrimsonAlert,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Toggle 1: Owner Voiceprint Lock
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "শুধু আমার ভয়েস লক (Owner Voice Lock)",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = palette.textPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                    Text(
                        text = if (enrollment.isEnrolled) {
                            "অন্য মানুষ, টিভি বা ইউটিউবের কণ্ঠস্বর অটো-ইগনোর করবে"
                        } else {
                            "চালু করতে আগে উপরে ৩ ধাপে আপনার ভয়েস রেকর্ড করুন"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(color = palette.textSecondary)
                    )
                }
                Switch(
                    checked = settings.ownerVoiceLockEnabled && enrollment.isEnrolled,
                    enabled = enrollment.isEnrolled,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(ownerVoiceLockEnabled = enabled) }
                    },
                    modifier = Modifier.testTag("owner_voice_lock_switch"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = HudDeepSpace,
                        checkedTrackColor = HudEmerald
                    )
                )
            }

            // Toggle 2: YouTube / Phone Media Speaker Shield
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.VolumeOff,
                        contentDescription = null,
                        tint = if (settings.mediaSpeakerShieldEnabled) palette.primary else palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "ইউটিউব ও মোবাইলের সাউন্ড শিল্ড",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = palette.textPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        )
                        Text(
                            text = "ইউটিউব গান, ভিডিও বা ফোনের স্পিকারের আওয়াজ ডিটেক্ট করা ব্লক করবে",
                            style = MaterialTheme.typography.labelSmall.copy(color = palette.textSecondary)
                        )
                    }
                }
                Switch(
                    checked = settings.mediaSpeakerShieldEnabled,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(mediaSpeakerShieldEnabled = enabled) }
                    },
                    modifier = Modifier.testTag("media_speaker_shield_switch"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = HudDeepSpace,
                        checkedTrackColor = palette.primary
                    )
                )
            }

            // Toggle 3: Full Pilot Smooth Wake Guard (Fixes mic blinking up & down!)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Shield,
                        contentDescription = null,
                        tint = if (settings.pilotSmoothWakeGuardEnabled) HudEmerald else palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "Full Pilot স্মুথ মাইক গার্ড",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = palette.textPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        )
                        Text(
                            text = "মাইক বারবার আপ-ডাউন হওয়া বন্ধ করবে — শুধু আপনি কথা বললেই নীরবে অন হবে",
                            style = MaterialTheme.typography.labelSmall.copy(color = palette.textSecondary)
                        )
                    }
                }
                Switch(
                    checked = settings.pilotSmoothWakeGuardEnabled,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(pilotSmoothWakeGuardEnabled = enabled) }
                    },
                    modifier = Modifier.testTag("pilot_smooth_guard_switch"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = HudDeepSpace,
                        checkedTrackColor = HudEmerald
                    )
                )
            }

            // Voice Match Strictness Slider (shown when enrolled)
            if (enrollment.isEnrolled) {
                val strictnessPct = (settings.ownerVoiceStrictness * 100f).roundToInt()
                val strictnessLabel = when {
                    settings.ownerVoiceStrictness < 0.42f -> "নরম (Relaxed)"
                    settings.ownerVoiceStrictness > 0.68f -> "কঠোর (Strict)"
                    else -> "সুষম (Balanced)"
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "ভয়েস ম্যাচ কড়াকড়ি (Strictness)",
                            style = MaterialTheme.typography.labelMedium.copy(color = palette.textPrimary)
                        )
                        Text(
                            text = "$strictnessLabel • $strictnessPct%",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                color = palette.primary,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                    Slider(
                        value = settings.ownerVoiceStrictness.coerceIn(0.25f, 0.85f),
                        onValueChange = { v ->
                            onUpdateSettings { it.copy(ownerVoiceStrictness = v.coerceIn(0.25f, 0.85f)) }
                        },
                        valueRange = 0.25f..0.85f,
                        modifier = Modifier.testTag("owner_voice_strictness_slider"),
                        colors = SliderDefaults.colors(
                            thumbColor = palette.primary,
                            activeTrackColor = palette.primary,
                            inactiveTrackColor = palette.borderPrimary.copy(alpha = 0.4f)
                        )
                    )
                }
            }
        }
    }
}
