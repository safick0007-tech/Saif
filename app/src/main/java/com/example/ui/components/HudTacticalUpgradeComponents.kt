package com.example.ui.components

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeviceThermostat
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenSearchDesktop
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.ai.TranslatorLanguagePair
import com.example.core.notifications.NotificationReaderUiState
import com.example.data.AssistantSettings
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
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.OrbitronFamily
import com.example.viewmodel.LiveScreenAssistCardData
import com.example.viewmodel.MorningBriefingCardData
import com.example.viewmodel.SuitDiagnosticsCardData
import com.example.viewmodel.VoiceTranslatorUiState
import java.util.Locale

/**
 * 1. Live Screen Assistant HUD Card (explains, translates to Bangla, or drafts smart replies
 *    from visible non-financial screen content captured via JarvisAccessibilityService).
 */
@Composable
fun LiveScreenAssistantCard(
    data: LiveScreenAssistCardData,
    isBangla: Boolean,
    onSpeak: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    HudGlassCard(
        modifier = modifier.testTag("live_screen_assistant_card"),
        accentGold = true,
        contentPadding = 12.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = Icons.Default.ScreenSearchDesktop,
                    contentDescription = "Live Screen Assistant",
                    tint = JarvisGoldBright,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Column {
                    Text(
                        text = if (isBangla) "লাইভ স্ক্রিন অ্যাসিস্ট্যান্ট" else "LIVE SCREEN ASSISTANT",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = OrbitronFamily,
                            color = JarvisGoldBright,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Text(
                        text = "${if (isBangla) data.mode.labelBn else data.mode.labelEn} • ${data.sourcePackage.substringAfterLast('.').ifBlank { "Screen" }}",
                        style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright)
                    )
                }
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(32.dp)
                    .testTag("dismiss_screen_assist_button")
            ) {
                Icon(Icons.Default.Close, contentDescription = "Close screen assistant", tint = HudTextSecondary, modifier = Modifier.size(16.dp))
            }
        }

        Spacer(Modifier.height(8.dp))

        when {
            data.isLoading -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = ArcCyan)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isBangla) "স্ক্রিনের লেখা বিশ্লেষণ করা হচ্ছে..." else "Analyzing visible screen text...",
                        style = MaterialTheme.typography.bodySmall.copy(color = ArcCyanBright)
                    )
                }
            }
            !data.errorMessage.isNullOrBlank() -> {
                Text(
                    text = data.errorMessage,
                    style = MaterialTheme.typography.bodySmall.copy(color = HudCrimsonAlert)
                )
            }
            else -> {
                Text(
                    text = data.aiResponse,
                    style = MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary)
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onSpeak(data.aiResponse) },
                        border = BorderStroke(1.dp, ArcCyan),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("screen_assist_speak_button")
                    ) {
                        Icon(Icons.Default.VolumeUp, contentDescription = null, tint = ArcCyanBright, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isBangla) "শোনো" else "Speak", color = ArcCyanBright, fontSize = 12.sp)
                    }
                    Button(
                        onClick = { clipboard.setText(AnnotatedString(data.aiResponse)) },
                        colors = ButtonDefaults.buttonColors(containerColor = JarvisGold, contentColor = HudDeepSpace),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("screen_assist_copy_button")
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isBangla) "কপি করুন" else "Copy", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

/**
 * 2. Hands-Free Smart Notification Reader & Direct Inline Voice Reply HUD Banner
 *    (WhatsApp, Messenger, Telegram, SMS via RemoteInput with explicit user confirmation).
 */
@Composable
fun SmartNotificationReplyBanner(
    state: NotificationReaderUiState,
    isBangla: Boolean,
    onUpdateDraft: (String) -> Unit,
    onVoiceDictateReply: () -> Unit,
    onConfirmSendReply: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val active = state.activeIncoming ?: return
    HudGlassCard(
        modifier = modifier.testTag("smart_notification_reply_banner"),
        accentGold = true,
        contentPadding = 12.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = Icons.Default.NotificationsActive,
                    contentDescription = "Incoming message",
                    tint = JarvisGoldBright,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${(if (isBangla) active.appNameBn else active.appNameEn).uppercase(Locale.ROOT)} • ${active.sender}",
                    style = MaterialTheme.typography.labelLarge.copy(
                        color = JarvisGoldBright,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(30.dp)
                    .testTag("dismiss_notification_banner_button")
            ) {
                Icon(Icons.Default.Close, contentDescription = "Dismiss notification", tint = HudTextSecondary, modifier = Modifier.size(16.dp))
            }
        }

        Spacer(Modifier.height(4.dp))
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = HudDeepSpace,
            border = BorderStroke(1.dp, HudBorderCyan),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "“${active.message}”",
                style = MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
            )
        }

        if (active.canDirectReply) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = state.pendingReplyDraft,
                onValueChange = onUpdateDraft,
                placeholder = {
                    Text(
                        text = if (isBangla) "ভয়েস দিয়ে বলুন বা রিপ্লাই লিখুন..." else "Speak or type your direct reply...",
                        style = MaterialTheme.typography.bodySmall.copy(color = HudTextMuted)
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ArcCyan,
                    unfocusedBorderColor = HudBorderCyan,
                    focusedContainerColor = HudDeepSpace,
                    unfocusedContainerColor = HudDeepSpace,
                    focusedTextColor = HudTextPrimary,
                    unfocusedTextColor = HudTextPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("notification_reply_draft_input")
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onVoiceDictateReply,
                    border = BorderStroke(1.dp, ArcCyan),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("notification_voice_reply_button")
                ) {
                    Icon(Icons.Default.Mic, contentDescription = null, tint = ArcCyanBright, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (isBangla) "ভয়েস রিপ্লাই" else "Voice Reply",
                        color = ArcCyanBright,
                        fontSize = 12.sp
                    )
                }
                Button(
                    onClick = onConfirmSendReply,
                    enabled = state.pendingReplyDraft.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = HudEmerald, contentColor = HudDeepSpace),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("notification_confirm_send_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (isBangla) "নিশ্চিত ও পাঠান" else "Confirm & Send",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

/**
 * 3. Suit Diagnostics Holographic HUD Card
 *    (Battery % + Temperature, RAM usage, Storage Free/Total, Network/Wi-Fi).
 */
@Composable
fun SuitDiagnosticsHudCard(
    data: SuitDiagnosticsCardData,
    isBangla: Boolean,
    onRefresh: () -> Unit,
    onSpeak: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    HudGlassCard(
        modifier = modifier.testTag("suit_diagnostics_hud_card"),
        contentPadding = 12.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Memory, contentDescription = null, tint = ArcCyanBright, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (isBangla) "মার্ক-৫৭ সিস্টেম ডায়াগনস্টিক" else "MARK-LVII SUIT DIAGNOSTICS",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = OrbitronFamily,
                        color = ArcCyanBright,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
            Row {
                IconButton(onClick = { onSpeak(data.spokenReport) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.VolumeUp, contentDescription = "Speak diagnostics", tint = JarvisGold, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onRefresh, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh diagnostics", tint = ArcCyan, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp).testTag("dismiss_suit_diagnostics_button")) {
                    Icon(Icons.Default.Close, contentDescription = "Close diagnostics", tint = HudTextSecondary, modifier = Modifier.size(16.dp))
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DiagMetricTile(
                icon = Icons.Default.BatteryChargingFull,
                label = if (isBangla) "ব্যাটারি" else "POWER CELL",
                value = "${data.batteryPercent}%${if (data.isCharging) " ⚡" else ""}",
                accent = if (data.batteryPercent >= 25) HudEmerald else HudCrimsonAlert,
                modifier = Modifier.weight(1f)
            )
            DiagMetricTile(
                icon = Icons.Default.DeviceThermostat,
                label = if (isBangla) "তাপমাত্রা" else "CORE TEMP",
                value = String.format(Locale.US, "%.1f°C", data.batteryTempC),
                accent = if (data.batteryTempC < 41f) ArcCyanBright else JarvisGoldBright,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(6.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DiagMetricTile(
                icon = Icons.Default.Memory,
                label = if (isBangla) "র‍্যাম" else "RAM LOAD",
                value = String.format(Locale.US, "%.1f / %.1f GB", data.ramUsedGb, data.ramTotalGb),
                accent = ArcCyanBright,
                modifier = Modifier.weight(1f)
            )
            DiagMetricTile(
                icon = Icons.Default.Storage,
                label = if (isBangla) "স্টোরেজ ফ্রি" else "STORAGE FREE",
                value = String.format(Locale.US, "%.1f / %.0f GB", data.storageFreeGb, data.storageTotalGb),
                accent = JarvisGoldBright,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(6.dp))

        Surface(
            shape = RoundedCornerShape(8.dp),
            color = HudDeepSpace,
            border = BorderStroke(1.dp, if (data.isOffline) HudCrimsonAlert.copy(alpha = 0.6f) else HudEmerald.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Wifi,
                    contentDescription = "Network status",
                    tint = if (data.isOffline) HudCrimsonAlert else HudEmerald,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${if (isBangla) "নেটওয়ার্ক" else "COMMS UPLINK"}: ${data.networkLabel}",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = JetBrainsMonoFamily,
                        color = HudTextPrimary
                    )
                )
            }
        }
    }
}

@Composable
private fun DiagMetricTile(
    icon: ImageVector,
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = HudDeepSpace,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(label, style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary, fontSize = 10.sp))
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = JetBrainsMonoFamily,
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
            )
        }
    }
}

/**
 * 4. Daily Morning Briefing Cinematic HUD Card ("গুড মর্নিং জার্ভিস" / "Good Morning JARVIS").
 */
@Composable
fun MorningBriefingHudCard(
    data: MorningBriefingCardData,
    isBangla: Boolean,
    onSpeak: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    HudGlassCard(
        modifier = modifier.testTag("morning_briefing_hud_card"),
        accentGold = true,
        contentPadding = 12.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.WbTwilight, contentDescription = null, tint = JarvisGoldBright, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Column {
                    Text(
                        text = data.greetingTitle,
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = JarvisGoldBright,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Text(
                        text = "${data.dateLine} • ${data.timeAmPm}",
                        style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright)
                    )
                }
            }
            Row {
                IconButton(onClick = { onSpeak(data.spokenScript) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.VolumeUp, contentDescription = "Replay briefing", tint = ArcCyanBright, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp).testTag("dismiss_morning_briefing_button")) {
                    Icon(Icons.Default.Close, contentDescription = "Close briefing", tint = HudTextSecondary, modifier = Modifier.size(16.dp))
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        if (data.isLoading) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = JarvisGold)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isBangla) "মর্নিং ব্রিফিং ও আবহাওয়া প্রস্তুত হচ্ছে..." else "Synthesizing morning briefing & weather...",
                    style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
                )
            }
        } else {
            Text(
                text = data.weatherSummary,
                style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary)
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "• ${data.batteryLine}\n• ${
                    if (isBangla) {
                        "আজকের শিডিউল ছবি: ${data.todayScheduledPhotosCount}টি • রিমাইন্ডার: ${data.pendingRemindersCount}টি"
                    } else {
                        "Today's Scheduled Photos: ${data.todayScheduledPhotosCount} • Pending Reminders: ${data.pendingRemindersCount}"
                    }
                }",
                style = MaterialTheme.typography.labelMedium.copy(color = ArcCyanBright)
            )
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = HudDeepSpace,
                border = BorderStroke(1.dp, HudBorderGold),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "“${data.inspiringThought}”",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = JarvisGoldBright,
                        fontStyle = FontStyle.Italic
                    ),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
        }
    }
}

/**
 * 5. Real-Time Two-Way Voice Translator HUD Panel ("দোভাষী মোড" / "Translator Mode"):
 *    Supports Bangla ⇄ English and Bangla ⇄ Hindi with instant spoken audio output.
 */
@Composable
fun VoiceTranslatorHudPanel(
    state: VoiceTranslatorUiState,
    isListening: Boolean,
    isBangla: Boolean,
    onSelectPair: (TranslatorLanguagePair) -> Unit,
    onStartSpeakToTranslate: () -> Unit,
    onTranslateTypedText: (String) -> Unit,
    onSpeakTranslation: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    var typedInput by remember { mutableStateOf("") }

    HudGlassCard(
        modifier = modifier.testTag("voice_translator_hud_panel"),
        accentGold = true,
        contentPadding = 12.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Translate, contentDescription = null, tint = ArcCyanBright, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (isBangla) "দোভাষী মোড // লাইভ অনুবাদ" else "TRANSLATOR MODE // TWO-WAY",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = OrbitronFamily,
                        color = ArcCyanBright,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(32.dp)
                    .testTag("close_translator_panel_button")
            ) {
                Icon(Icons.Default.Close, contentDescription = "Close translator", tint = HudTextSecondary, modifier = Modifier.size(16.dp))
            }
        }

        Spacer(Modifier.height(6.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TranslatorLanguagePair.entries.forEach { pairOption ->
                val selected = state.pair == pairOption
                FilterChip(
                    selected = selected,
                    onClick = { onSelectPair(pairOption) },
                    label = { Text(pairOption.chipLabel, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ArcCyan.copy(alpha = 0.25f),
                        selectedLabelColor = ArcCyanBright,
                        containerColor = HudDeepSpace,
                        labelColor = HudTextSecondary
                    ),
                    modifier = Modifier.testTag("translator_pair_${pairOption.code.lowercase()}")
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = onStartSpeakToTranslate,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isListening) JarvisGoldBright else ArcCyan,
                contentColor = HudDeepSpace
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("translator_mic_button")
        ) {
            Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = when {
                    state.isTranslating -> if (isBangla) "অনুবাদ হচ্ছে..." else "Translating..."
                    isListening -> if (isBangla) "শুনছি — যেকোনো ভাষায় বলুন..." else "Listening — Speak in either language..."
                    else -> if (isBangla) "বলুন ও অনুবাদ করুন (${state.pair.chipLabel})" else "Speak to Translate (${state.pair.chipLabel})"
                },
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = typedInput,
                onValueChange = { typedInput = it },
                placeholder = {
                    Text(
                        text = if (isBangla) "অথবা এখানে লিখে অনুবাদ করুন..." else "Or type phrase to translate...",
                        style = MaterialTheme.typography.bodySmall.copy(color = HudTextMuted)
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ArcCyan,
                    unfocusedBorderColor = HudBorderCyan,
                    focusedContainerColor = HudDeepSpace,
                    unfocusedContainerColor = HudDeepSpace,
                    focusedTextColor = HudTextPrimary,
                    unfocusedTextColor = HudTextPrimary
                ),
                modifier = Modifier.weight(1f)
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = JarvisGold,
                modifier = Modifier
                    .size(48.dp)
                    .clickable {
                        if (typedInput.isNotBlank()) {
                            onTranslateTypedText(typedInput.trim())
                            typedInput = ""
                        }
                    }
                    .testTag("translator_send_typed_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Translate typed text", tint = HudDeepSpace, modifier = Modifier.size(18.dp))
                }
            }
        }

        if (state.isTranslating) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = JarvisGold)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isBangla) "তাৎক্ষণিক অনুবাদ তৈরি হচ্ছে..." else "Running neural translation...",
                    style = MaterialTheme.typography.labelSmall.copy(color = JarvisGoldBright)
                )
            }
        }

        state.errorMessage?.let { err ->
            Spacer(Modifier.height(6.dp))
            Text(err, style = MaterialTheme.typography.bodySmall.copy(color = HudCrimsonAlert))
        }

        if (state.lastOriginalText.isNotBlank() && state.lastTranslatedText.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = HudDeepSpace,
                border = BorderStroke(1.dp, HudBorderCyan),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text(
                        text = "ORIGINAL (${state.sourceLangLabel.uppercase(Locale.ROOT)})",
                        style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary, fontSize = 10.sp)
                    )
                    Text(
                        text = state.lastOriginalText,
                        style = MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary)
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "TRANSLATION (${state.targetLangLabel.uppercase(Locale.ROOT)})",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = JarvisGoldBright,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp
                            )
                        )
                        Row {
                            IconButton(
                                onClick = { onSpeakTranslation(state.lastTranslatedText) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.VolumeUp, contentDescription = "Speak translation", tint = ArcCyanBright, modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = { clipboard.setText(AnnotatedString(state.lastTranslatedText)) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy translation", tint = HudTextSecondary, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                    Text(
                        text = state.lastTranslatedText,
                        style = MaterialTheme.typography.titleMedium.copy(
                            color = ArcCyanBright,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                }
            }
        }
    }
}

/**
 * 6. Tactical Upgrade Pack Control Settings Card (Control Tab):
 *    - Hands-Free Smart Notification Reader toggle (default OFF) + one-tap Notification Access setup
 *    - Do Not Disturb (Ringer Mode Control) one-tap permission setup
 *    - Direct Memory Vault entry card with saved memory count
 *    - Quick test buttons for Suit Diagnostics & Daily Morning Briefing
 */
@Composable
fun TacticalUpgradeSettingsCard(
    settings: AssistantSettings,
    notificationState: NotificationReaderUiState,
    hasDndPolicyAccess: Boolean,
    memoryCount: Int,
    onToggleNotificationReader: (Boolean) -> Unit,
    onOpenNotificationAccessSettings: () -> Unit,
    onOpenDndPolicySettings: () -> Unit,
    onOpenMemoryVault: () -> Unit,
    onRunSuitDiagnostics: () -> Unit,
    onRunMorningBriefing: () -> Unit
) {
    val notifAccessOk = notificationState.isOperational
    HudGlassCard(accentGold = true) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = JarvisGoldBright, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "TACTICAL UPGRADE PACK (6 MODULES)",
                    style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "Smart Notification Reader & Direct Reply, Live Screen Assistant, Long-Term Memory Vault, Suit Diagnostics, Daily Morning Briefing & Two-Way Voice Translator.",
            style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
        )

        Spacer(Modifier.height(10.dp))

        // Smart Notification Reader Toggle + Access Badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Smart Notification Reader (Default OFF)",
                    style = MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary, fontWeight = FontWeight.SemiBold)
                )
                Text(
                    text = "Reads WhatsApp, Messenger, Telegram & SMS aloud and supports inline voice reply.",
                    style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                )
            }
            Switch(
                checked = settings.smartNotificationReaderEnabled,
                onCheckedChange = onToggleNotificationReader,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = HudDeepSpace,
                    checkedTrackColor = HudEmerald,
                    uncheckedThumbColor = HudTextSecondary,
                    uncheckedTrackColor = HudPanelDark
                ),
                modifier = Modifier.testTag("smart_notification_reader_switch")
            )
        }

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onOpenNotificationAccessSettings,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (notifAccessOk) HudEmerald else ArcCyan,
                    contentColor = HudDeepSpace
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("open_notification_access_button")
            ) {
                Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (notifAccessOk) "Notif Access: ON" else "Grant Notif Access",
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }

            Button(
                onClick = onOpenDndPolicySettings,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (hasDndPolicyAccess) HudEmerald else JarvisGold,
                    contentColor = HudDeepSpace
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("open_dnd_access_button")
            ) {
                Icon(Icons.Default.DoNotDisturbOn, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (hasDndPolicyAccess) "Ringer DND: ON" else "Grant DND Access",
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Memory Vault Quick-Access Card inside Control / Settings
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = HudDeepSpace,
            border = BorderStroke(1.dp, HudBorderCyan),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenMemoryVault)
                .testTag("settings_open_memory_vault_button")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Memory, contentDescription = null, tint = ArcCyanBright, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Memory Vault ($memoryCount saved)",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = ArcCyanBright,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Text(
                            text = "View, search & delete JARVIS long-term personal memories",
                            style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                        )
                    }
                }
                Icon(Icons.Default.OpenInNew, contentDescription = "Open Memory Vault", tint = JarvisGoldBright, modifier = Modifier.size(18.dp))
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onRunSuitDiagnostics,
                border = BorderStroke(1.dp, ArcCyan),
                modifier = Modifier
                    .weight(1f)
                    .testTag("settings_run_diagnostics_button")
            ) {
                Icon(Icons.Default.Shield, contentDescription = null, tint = ArcCyanBright, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text("Suit Report", color = ArcCyanBright, fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = onRunMorningBriefing,
                border = BorderStroke(1.dp, JarvisGold),
                modifier = Modifier
                    .weight(1f)
                    .testTag("settings_run_morning_briefing_button")
            ) {
                Icon(Icons.Default.WbTwilight, contentDescription = null, tint = JarvisGoldBright, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text("Morning Brief", color = JarvisGoldBright, fontSize = 12.sp)
            }
        }
    }
}
