package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.accessibility.AccessibilityShieldUiState
import com.example.core.appagent.AppGuideEntry
import com.example.core.appagent.InAppAgentUiState
import com.example.core.appagent.PhoneAppGuideUiState
import com.example.core.screencast.ScreenCastUiState
import com.example.ui.components.HudGlassCard
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudBorderGold
import com.example.ui.theme.HudCrimsonAlert
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudPanelDark
import com.example.ui.theme.HudTextMuted
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.core.InstalledAppItem
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright

@Composable
internal fun AppGuideAndTaskAgentCard(
    installedApps: List<InstalledAppItem>,
    appGuide: PhoneAppGuideUiState,
    inAppAgent: InAppAgentUiState,
    screenCastState: ScreenCastUiState,
    accessibilityState: AccessibilityShieldUiState,
    onOpenAccessibilitySettings: () -> Unit,
    onLaunchApp: (String) -> Unit,
    onScanAllAppGuides: () -> Unit,
    onSelectAppGuide: (AppGuideEntry?) -> Unit,
    onStartInAppTask: (appQuery: String, goal: String) -> Unit,
    onStopInAppTask: () -> Unit,
    onStartScreenCast: () -> Unit = {},
    onStopScreenCast: () -> Unit = {},
    onToggleScreenCastMute: () -> Unit = {},
    onOpenAndGuideApp: (String?) -> Unit = {}
) {
    var targetAppInput by rememberSaveable { mutableStateOf("") }
    var taskGoalInput by rememberSaveable { mutableStateOf("") }
    var guideFilter by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf("সব") }
    var showAllGuideEntries by rememberSaveable { mutableStateOf(false) }

    HudGlassCard(accentGold = inAppAgent.isRunning || screenCastState.isCasting) {
        // Header + Safety Shield Badge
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
                    imageVector = Icons.Default.AutoFixHigh,
                    contentDescription = "AI Master Screen Share and Task Agent",
                    tint = ArcCyanBright,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "AI MASTER • SCREEN SHARE & AGENT",
                    style = MaterialTheme.typography.labelLarge.copy(
                        color = ArcCyanBright,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = HudEmerald.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, HudEmerald.copy(alpha = 0.65f))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Shield,
                        contentDescription = "Safety Shield Active",
                        tint = HudEmerald,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "সেফটি শিল্ড",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = HudEmerald,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "লাইভ স্ক্রিন শেয়ারিং (Casting) চালু করলে JARVIS AI Master আপনার পুরো স্ক্রিন চোখে দেখবে, আপনার কথা স্পষ্ট শুনবে ও উত্তর দেবে—এবং যেকোনো অ্যাপে পড়া, লেখা, বিশ্লেষণ, স্মার্ট আইডিয়া দেওয়া ও A-to-Z কাজ মুহূর্তেই করে দেবে।",
            style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
        )

        Spacer(Modifier.height(10.dp))
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (screenCastState.isCasting) ArcCyan.copy(alpha = 0.14f) else HudDeepSpace,
            border = BorderStroke(
                1.dp,
                when {
                    screenCastState.safetyShieldPaused -> JarvisGold
                    screenCastState.isCasting -> ArcCyan
                    else -> HudBorderCyan.copy(alpha = 0.6f)
                }
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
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
                            imageVector = if (screenCastState.isCasting) {
                                Icons.Default.ScreenShare
                            } else {
                                Icons.Default.StopScreenShare
                            },
                            contentDescription = "AI Master Live Screen Share",
                            tint = if (screenCastState.isCasting) HudEmerald else ArcCyanBright,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "AI Master লাইভ স্ক্রিন শেয়ারিং",
                                style = MaterialTheme.typography.titleSmall.copy(
                                    color = if (screenCastState.isCasting) ArcCyanBright else HudTextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                            Text(
                                text = screenCastState.liveStatusText.ifBlank {
                                    "চালু করলে সব অ্যাপে টু-ওয়ে ভয়েস + লাইভ স্ক্রিন ভিশন কাজ করবে"
                                },
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (screenCastState.isCasting) HudEmerald else HudTextSecondary
                                )
                            )
                        }
                    }
                    if (screenCastState.isCasting) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = HudEmerald.copy(alpha = 0.18f),
                            border = BorderStroke(1.dp, HudEmerald)
                        ) {
                            Text(
                                text = "LIVE • ${screenCastState.framesCapturedCount}f",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = HudEmerald,
                                    fontWeight = FontWeight.Bold
                                ),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            if (screenCastState.isCasting || screenCastState.isConnecting) {
                                onStopScreenCast()
                            } else {
                                onStartScreenCast()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (screenCastState.isCasting) HudCrimsonAlert else ArcCyan,
                            contentColor = if (screenCastState.isCasting) HudTextPrimary else HudDeepSpace
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("ai_master_screen_cast_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (screenCastState.isCasting) {
                                Icons.Default.StopScreenShare
                            } else {
                                Icons.Default.ScreenShare
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = when {
                                screenCastState.isConnecting -> "কানেক্ট হচ্ছে..."
                                screenCastState.isCasting -> "স্ক্রিন শেয়ারিং বন্ধ করুন"
                                else -> "স্ক্রিন শেয়ারিং চালু করুন"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (screenCastState.isCasting) {
                        val cardContext = LocalContext.current
                        OutlinedButton(
                            onClick = onToggleScreenCastMute,
                            border = BorderStroke(
                                1.dp,
                                if (screenCastState.isMuted) JarvisGold else ArcCyan
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("ai_master_screen_cast_mute_button")
                        ) {
                            Icon(
                                imageVector = if (screenCastState.isMuted) {
                                    Icons.Default.MicOff
                                } else {
                                    Icons.Default.Mic
                                },
                                contentDescription = if (screenCastState.isMuted) "Unmute Mic" else "Mute Mic",
                                tint = if (screenCastState.isMuted) JarvisGoldBright else ArcCyanBright,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (screenCastState.isMuted) "আনমিউট" else "মিউট",
                                color = if (screenCastState.isMuted) JarvisGoldBright else ArcCyanBright,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                com.example.core.screencast.ScreenCastForegroundService.restartMic(cardContext)
                            },
                            border = BorderStroke(1.dp, HudEmerald.copy(alpha = 0.75f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("ai_master_screen_cast_reset_mic_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Reset Live Mic",
                                tint = HudEmerald,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                if (screenCastState.isCasting) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (screenCastState.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                            contentDescription = "Live Mic Signal",
                            tint = when {
                                screenCastState.isMuted -> JarvisGold
                                screenCastState.isVoiceListening -> HudEmerald
                                else -> ArcCyanBright
                            },
                            modifier = Modifier.size(15.dp)
                        )
                        LinearProgressIndicator(
                            progress = {
                                if (screenCastState.isMuted || !screenCastState.isVoiceListening) {
                                    0f
                                } else {
                                    screenCastState.voiceLevel.coerceIn(0.05f, 1f)
                                }
                            },
                            color = if (screenCastState.voiceLevel > 0.35f) HudEmerald else ArcCyanBright,
                            trackColor = HudPanelDark,
                            modifier = Modifier
                                .weight(1f)
                                .height(6.dp)
                        )
                        if (screenCastState.activeMicSource.isNotBlank()) {
                            Text(
                                text = screenCastState.activeMicSource,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = HudTextSecondary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            )
                        }
                    }
                }

                if (screenCastState.isCasting &&
                    (screenCastState.lastUserSpeech.isNotBlank() ||
                        screenCastState.lastJarvisReply.isNotBlank() ||
                        screenCastState.lastActionExecuted.isNotBlank())
                ) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = HudPanelDark,
                        border = BorderStroke(1.dp, HudBorderCyan.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (screenCastState.lastUserSpeech.isNotBlank()) {
                                Text(
                                    text = "আপনি: ${screenCastState.lastUserSpeech}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = ArcCyanBright,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                            }
                            if (screenCastState.lastActionExecuted.isNotBlank()) {
                                Text(
                                    text = "⚡ অ্যাকশন: ${screenCastState.lastActionExecuted}",
                                    style = MaterialTheme.typography.labelSmall.copy(color = HudEmerald)
                                )
                            }
                            if (screenCastState.lastJarvisReply.isNotBlank()) {
                                Text(
                                    text = "JARVIS: ${screenCastState.lastJarvisReply}",
                                    style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary)
                                )
                            }
                        }
                    }
                }

                screenCastState.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall.copy(color = HudCrimsonAlert)
                    )
                }
            }
        }

        // Accessibility notice when not connected
        if (!accessibilityState.isServiceConnected || inAppAgent.needsAccessibilityPermission) {
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = JarvisGold.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, HudBorderGold),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text(
                        text = "অ্যাপের ভিতরে কাজ করতে Accessibility সার্ভিস চালু থাকা দরকার।",
                        style = MaterialTheme.typography.bodySmall.copy(color = JarvisGoldBright)
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = onOpenAccessibilitySettings,
                        border = BorderStroke(1.dp, JarvisGold),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("in_app_agent_enable_a11y_button")
                    ) {
                        Text(
                            text = "Accessibility অন করুন",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = JarvisGoldBright,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            text = "১. নিরাপদ ইন-অ্যাপ টাস্ক এজেন্ট (অ্যাপের ভিতরে কাজ করান)",
            style = MaterialTheme.typography.labelMedium.copy(
                color = JarvisGoldBright,
                fontWeight = FontWeight.SemiBold
            )
        )
        Spacer(Modifier.height(6.dp))

        // Quick-pick app chips from installed apps
        if (installedApps.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                installedApps.take(12).forEach { app ->
                    val isSelected = targetAppInput.equals(app.label, ignoreCase = true)
                    FilterChip(
                        selected = isSelected,
                        onClick = { targetAppInput = app.label },
                        label = { Text(app.label, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ArcCyan.copy(alpha = 0.25f),
                            selectedLabelColor = ArcCyanBright,
                            containerColor = HudDeepSpace,
                            labelColor = HudTextPrimary
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isSelected,
                            borderColor = HudBorderCyan,
                            selectedBorderColor = ArcCyan
                        )
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        }

        OutlinedTextField(
            value = targetAppInput,
            onValueChange = { targetAppInput = it },
            label = { Text("কোন অ্যাপে কাজ করবেন?") },
            placeholder = { Text("যেমন: YouTube, Maps, Settings") },
            singleLine = true,
            colors = hudTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("in_app_agent_app_input")
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = taskGoalInput,
            onValueChange = { taskGoalInput = it },
            label = { Text("ভিতরে কী কাজ করতে হবে?") },
            placeholder = { Text("যেমন: কিশোর কুমারের গান সার্চ করো") },
            singleLine = true,
            colors = hudTextFieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("in_app_agent_goal_input")
        )
        Spacer(Modifier.height(8.dp))

        if (inAppAgent.isRunning) {
            Button(
                onClick = onStopInAppTask,
                colors = ButtonDefaults.buttonColors(
                    containerColor = HudCrimsonAlert,
                    contentColor = HudTextPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("in_app_agent_stop_button")
            ) {
                Text(
                    text = "STOP — এজেন্টের কাজ এখনই থামান",
                    fontWeight = FontWeight.Bold
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onStartInAppTask(targetAppInput, taskGoalInput) },
                    enabled = targetAppInput.isNotBlank() && taskGoalInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ArcCyan,
                        contentColor = HudDeepSpace
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("in_app_agent_start_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Start in-app task",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "কাজ শুরু করুন",
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedButton(
                    onClick = { onOpenAndGuideApp(targetAppInput.trim().ifBlank { null }) },
                    border = BorderStroke(1.dp, JarvisGold),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("in_app_agent_guide_screen_button")
                ) {
                    Text(
                        text = "গাইডলাইন",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = JarvisGoldBright,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }
        }

        // Live In-App Agent Execution Status
        if (inAppAgent.isRunning ||
            inAppAgent.stepHistory.isNotEmpty() ||
            inAppAgent.completedSummary != null ||
            inAppAgent.errorMessage != null
        ) {
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = HudDeepSpace,
                border = BorderStroke(
                    1.dp,
                    when {
                        inAppAgent.isRunning -> JarvisGold
                        inAppAgent.errorMessage != null -> HudCrimsonAlert.copy(alpha = 0.7f)
                        else -> HudEmerald.copy(alpha = 0.7f)
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    if (inAppAgent.isRunning) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "চলমান: ${inAppAgent.targetAppLabel.ifBlank { "অ্যাপ" }}",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    color = JarvisGoldBright,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                            Text(
                                text = "ধাপ ${inAppAgent.currentStep}/${inAppAgent.maxSteps}",
                                style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright)
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = {
                                (inAppAgent.currentStep.toFloat() / inAppAgent.maxSteps.coerceAtLeast(1).toFloat())
                                    .coerceIn(0.08f, 1f)
                            },
                            color = JarvisGold,
                            trackColor = HudPanelDark,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (inAppAgent.statusMessage.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = inAppAgent.statusMessage,
                                style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary)
                            )
                        }
                    }

                    inAppAgent.completedSummary?.let { summary ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Completed",
                                tint = HudEmerald,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = summary,
                                style = MaterialTheme.typography.bodySmall.copy(color = HudEmerald)
                            )
                        }
                    }

                    inAppAgent.errorMessage?.let { err ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = "Warning",
                                tint = HudCrimsonAlert,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall.copy(color = HudCrimsonAlert)
                            )
                        }
                    }

                    if (inAppAgent.stepHistory.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        inAppAgent.stepHistory.takeLast(4).forEach { step ->
                            Text(
                                text = "• $step",
                                style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = HudBorderCyan.copy(alpha = 0.35f))
        Spacer(Modifier.height(12.dp))

        // Section 2: Phone App Guide Scanner
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Apps,
                    contentDescription = "Installed App Guide",
                    tint = JarvisGold,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "২. ফোনের সব অ্যাপের কাজ গাইড",
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = JarvisGoldBright,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }
            if (appGuide.entries.isNotEmpty()) {
                Text(
                    text = "${appGuide.entries.size}টি অ্যাপ",
                    style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright)
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Button(
            onClick = onScanAllAppGuides,
            enabled = !appGuide.isLoading,
            colors = ButtonDefaults.buttonColors(
                containerColor = JarvisGold,
                contentColor = HudDeepSpace
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("scan_all_apps_guide_button")
        ) {
            if (appGuide.isLoading) {
                CircularProgressIndicator(
                    color = HudDeepSpace,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("অ্যাপগুলো বিশ্লেষণ করা হচ্ছে...", fontWeight = FontWeight.Bold)
            } else {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Scan all installed apps",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (appGuide.entries.isEmpty()) {
                        "সব অ্যাপের কাজ স্ক্যান করুন"
                    } else {
                        "আবার স্ক্যান করুন"
                    },
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (appGuide.summarySpokenBn.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = HudDeepSpace,
                border = BorderStroke(1.dp, HudBorderCyan.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = appGuide.summarySpokenBn,
                    style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary),
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        appGuide.errorMessage?.let { err ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall.copy(color = HudCrimsonAlert)
            )
        }

        if (appGuide.entries.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = guideFilter,
                onValueChange = { guideFilter = it },
                placeholder = { Text("অ্যাপের নাম বা কাজ দিয়ে খুঁজুন...") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "Search apps",
                        tint = ArcCyan
                    )
                },
                singleLine = true,
                colors = hudTextFieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("app_guide_search_input")
            )

            val categories = remember(appGuide.entries) {
                listOf("সব") + appGuide.entries.map { it.category }.distinct().take(10)
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                categories.forEach { cat ->
                    val active = selectedCategory == cat
                    FilterChip(
                        selected = active,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = JarvisGold.copy(alpha = 0.24f),
                            selectedLabelColor = JarvisGoldBright,
                            containerColor = HudDeepSpace,
                            labelColor = HudTextSecondary
                        )
                    )
                }
            }

            val filteredEntries = remember(appGuide.entries, guideFilter, selectedCategory) {
                appGuide.entries.filter { entry ->
                    val matchesCategory = selectedCategory == "সব" || entry.category == selectedCategory
                    val matchesQuery = guideFilter.isBlank() ||
                        entry.label.contains(guideFilter, ignoreCase = true) ||
                        entry.purposeBn.contains(guideFilter, ignoreCase = true) ||
                        entry.category.contains(guideFilter, ignoreCase = true)
                    matchesCategory && matchesQuery
                }
            }

            Spacer(Modifier.height(8.dp))
            if (filteredEntries.isEmpty()) {
                Text(
                    text = "এই ফিল্টারে কোনো অ্যাপ পাওয়া যায়নি।",
                    style = MaterialTheme.typography.bodySmall.copy(color = HudTextMuted)
                )
            } else {
                val visibleEntries = if (showAllGuideEntries) filteredEntries else filteredEntries.take(8)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    visibleEntries.forEach { entry ->
                        AppGuideEntryRow(
                            entry = entry,
                            isSelected = appGuide.selectedEntry?.packageName == entry.packageName,
                            isAgentRunning = inAppAgent.isRunning,
                            onSelect = { onSelectAppGuide(entry) },
                            onLaunch = { onLaunchApp(entry.label) },
                            onGuideApp = { onOpenAndGuideApp(entry.label) },
                            onRunQuickTask = { task ->
                                targetAppInput = entry.label
                                taskGoalInput = task
                                onStartInAppTask(entry.label, task)
                            }
                        )
                    }
                }

                if (filteredEntries.size > 8) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { showAllGuideEntries = !showAllGuideEntries },
                        border = BorderStroke(1.dp, HudBorderCyan),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("app_guide_toggle_more_button")
                    ) {
                        Text(
                            text = if (showAllGuideEntries) {
                                "কম দেখুন"
                            } else {
                                "আরও ${filteredEntries.size - 8}টি অ্যাপ দেখুন"
                            },
                            style = MaterialTheme.typography.labelMedium.copy(color = ArcCyanBright)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppGuideEntryRow(
    entry: AppGuideEntry,
    isSelected: Boolean,
    isAgentRunning: Boolean,
    onSelect: () -> Unit,
    onLaunch: () -> Unit,
    onGuideApp: () -> Unit,
    onRunQuickTask: (String) -> Unit
) {
    val borderColor = when {
        entry.isSafetyShieldProtected -> HudCrimsonAlert.copy(alpha = 0.65f)
        isSelected -> ArcCyan
        else -> HudBorderCyan.copy(alpha = 0.45f)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = HudDeepSpace,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect() }
            .testTag("app_guide_entry_${entry.packageName}")
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = entry.label,
                    style = MaterialTheme.typography.titleSmall.copy(
                        color = HudTextPrimary,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = ArcCyan.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = entry.category,
                        style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            if (entry.isSafetyShieldProtected) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Protected by Safety Shield",
                        tint = HudCrimsonAlert,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "সেফটি শিল্ড সুরক্ষিত — অটোমেশন বন্ধ (নিরাপত্তার জন্য)",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = HudCrimsonAlert,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = entry.purposeBn,
                style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
            )

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onLaunch,
                    border = BorderStroke(1.dp, HudBorderCyan),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Text(
                        text = "খুলুন",
                        style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright)
                    )
                }

                if (!entry.isSafetyShieldProtected) {
                    OutlinedButton(
                        onClick = onGuideApp,
                        enabled = !isAgentRunning,
                        border = BorderStroke(1.dp, ArcCyan),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 40.dp)
                    ) {
                        Text(
                            text = "খুলে গাইডলাইন",
                            style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright)
                        )
                    }
                }

                if (!entry.isSafetyShieldProtected && entry.quickTasksBn.isNotEmpty()) {
                    entry.quickTasksBn.take(2).forEach { task ->
                        OutlinedButton(
                            onClick = { onRunQuickTask(task) },
                            enabled = !isAgentRunning,
                            border = BorderStroke(1.dp, HudBorderGold),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.heightIn(min = 40.dp)
                        ) {
                            Text(
                                text = "⚡ $task",
                                style = MaterialTheme.typography.labelSmall.copy(color = JarvisGoldBright)
                            )
                        }
                    }
                }
            }
        }
    }
}
