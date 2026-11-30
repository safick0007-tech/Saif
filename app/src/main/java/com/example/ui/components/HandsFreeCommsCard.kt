package com.example.ui.components

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SpeakerPhone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.accessibility.AccessibilityShieldUiState
import com.example.core.comms.ContactCandidate
import com.example.data.AssistantSettings
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudCrimsonAlert
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudPanelDark
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.OrbitronFamily
import com.example.viewmodel.CommunicationPermissionsState
import com.example.viewmodel.PendingWhatsAppContactChoice

/**
 * Settings card in the Control Dashboard for managing:
 * 1. Voice-Activated Incoming Call Answering (`ANSWER_PHONE_CALLS`, `READ_PHONE_STATE`)
 * 2. Auto-Speakerphone on Voice Answer toggle
 * 3. Voice-Activated WhatsApp Composer & Auto-Sender (`READ_CONTACTS` + Accessibility status)
 */
@Composable
fun HandsFreeCommsSettingsCard(
    settings: AssistantSettings,
    commsState: CommunicationPermissionsState,
    accessibilityState: AccessibilityShieldUiState,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onPermissionsUpdated: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    val multiPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onPermissionsUpdated()
    }

    val callPermsReady = commsState.hasAnswerPhoneCalls && commsState.hasReadPhoneState
    val allCommsPermsReady = callPermsReady && commsState.hasReadContacts

    fun requestCallPermissions() {
        val perms = mutableListOf(Manifest.permission.READ_PHONE_STATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            perms.add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        multiPermLauncher.launch(perms.toTypedArray())
    }

    fun requestContactsPermission() {
        multiPermLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
    }

    fun requestAllCommsPermissions() {
        val perms = mutableListOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CONTACTS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            perms.add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        multiPermLauncher.launch(perms.toTypedArray())
    }

    HudGlassCard(accentGold = true) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.PhoneInTalk,
                    contentDescription = null,
                    tint = JarvisGoldBright,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "HANDS-FREE CALLS & WHATSAPP",
                    style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright)
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (allCommsPermsReady) HudEmerald.copy(alpha = 0.2f) else JarvisGold.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, if (allCommsPermsReady) HudEmerald else JarvisGold),
                modifier = Modifier.testTag("comms_permissions_status_badge")
            ) {
                Text(
                    text = if (allCommsPermsReady) "READY" else "SETUP",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = if (allCommsPermsReady) HudEmerald else JarvisGoldBright,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "Answer ringing calls by voice (Bangla/English) with instant OFFHOOK mic safety, and compose/auto-send WhatsApp messages with a mandatory Confirmation Gate.",
            style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
        )

        Spacer(Modifier.height(10.dp))

        // Toggle 1: Voice-Activated Call Answering
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Voice-Activated Call Answering",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = HudTextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                )
                Text(
                    text = "Say 'ফোনটা রিসিভ কর', 'কল ধরো', or 'Answer the call' while ringing",
                    style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                )
            }
            Switch(
                checked = settings.voiceCallAnswerEnabled,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(voiceCallAnswerEnabled = enabled) }
                    if (enabled && !callPermsReady) {
                        requestCallPermissions()
                    }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = HudDeepSpace,
                    checkedTrackColor = HudEmerald
                ),
                modifier = Modifier.testTag("voice_call_answer_switch")
            )
        }

        Spacer(Modifier.height(6.dp))

        // Toggle 2: Auto-Speakerphone on Voice Answer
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
                    imageVector = Icons.Default.SpeakerPhone,
                    contentDescription = null,
                    tint = if (settings.autoSpeakerphoneOnVoiceAnswer) ArcCyanBright else HudTextSecondary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        text = "Auto-Speakerphone on Voice Answer",
                        style = MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary)
                    )
                    Text(
                        text = "Automatically switch call audio to speakerphone",
                        style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                    )
                }
            }
            Switch(
                checked = settings.autoSpeakerphoneOnVoiceAnswer,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(autoSpeakerphoneOnVoiceAnswer = enabled) }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = HudDeepSpace,
                    checkedTrackColor = ArcCyan
                ),
                modifier = Modifier.testTag("auto_speakerphone_switch")
            )
        }

        Spacer(Modifier.height(10.dp))

        // Individual Runtime Permission Status Rows
        PermissionStatusActionRow(
            icon = Icons.Default.Call,
            label = "Call Answer & Ring State",
            detail = "ANSWER_PHONE_CALLS + READ_PHONE_STATE",
            granted = callPermsReady,
            actionLabel = "Grant",
            testTag = "grant_call_permissions_button",
            onAction = { requestCallPermissions() }
        )

        Spacer(Modifier.height(6.dp))

        PermissionStatusActionRow(
            icon = Icons.Default.Contacts,
            label = "Contacts Lookup (+91 Auto-Format)",
            detail = "READ_CONTACTS for WhatsApp recipient search",
            granted = commsState.hasReadContacts,
            actionLabel = "Grant",
            testTag = "grant_contacts_permission_button",
            onAction = { requestContactsPermission() }
        )

        Spacer(Modifier.height(6.dp))

        PermissionStatusActionRow(
            icon = Icons.Default.Security,
            label = "WhatsApp One-Shot Auto-Send",
            detail = if (accessibilityState.isOperational) {
                "Accessibility ON • Auto-clicks Send (10s gate, Financial Shield active)"
            } else {
                "Accessibility OFF • Still opens WhatsApp with message ready for manual Send"
            },
            granted = accessibilityState.isOperational,
            actionLabel = "Enable",
            testTag = "enable_whatsapp_accessibility_button",
            onAction = onOpenAccessibilitySettings
        )

        if (!allCommsPermsReady) {
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { requestAllCommsPermissions() },
                colors = ButtonDefaults.buttonColors(
                    containerColor = JarvisGold,
                    contentColor = HudDeepSpace
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("grant_all_comms_permissions_button")
            ) {
                Icon(Icons.Default.PhoneInTalk, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Text("Grant Call & Contacts Permissions", fontWeight = FontWeight.Bold)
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
                text = "VOICE EXAMPLES:\n• \"হোয়াটসঅ্যাপে রাহুল-কে মেসেজ পাঠাও আমি ১০ মিনিটে আসছি\"\n• \"Send a WhatsApp message to Rahul saying I'll be there soon\"\n• While ringing: \"ফোনটা রিসিভ কর\" / \"কল ধরো\" / \"Answer the call\"",
                style = MaterialTheme.typography.labelSmall.copy(color = HudTextPrimary),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
            )
        }
    }
}

@Composable
private fun PermissionStatusActionRow(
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

/**
 * Glowing HUD banner displayed whenever an incoming phone call is actively ringing.
 */
@Composable
fun IncomingCallVoiceBanner(
    autoSpeakerphone: Boolean,
    onAnswerNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = HudEmerald.copy(alpha = 0.16f),
        border = BorderStroke(1.5.dp, HudEmerald),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .testTag("incoming_call_voice_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Default.PhoneInTalk,
                    contentDescription = "Incoming phone call",
                    tint = HudEmerald,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = "INCOMING CALL // VOICE ANSWER ARMED",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = OrbitronFamily,
                            color = HudEmerald,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.5.sp
                        )
                    )
                    Text(
                        text = "Say \"Answer the call\" or \"ফোনটা রিসিভ কর\"${if (autoSpeakerphone) " (Speaker ON)" else ""}",
                        style = MaterialTheme.typography.labelSmall.copy(color = HudTextPrimary)
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = onAnswerNow,
                colors = ButtonDefaults.buttonColors(
                    containerColor = HudEmerald,
                    contentColor = HudDeepSpace
                ),
                modifier = Modifier.testTag("answer_incoming_call_button")
            ) {
                Text("Answer", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
        }
    }
}

/**
 * Disambiguation dialog shown when multiple Android Contacts match the spoken recipient name.
 */
@Composable
fun WhatsAppContactPickerDialog(
    choice: PendingWhatsAppContactChoice,
    onSelect: (ContactCandidate) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HudPanelDark,
        titleContentColor = JarvisGoldBright,
        textContentColor = HudTextPrimary,
        icon = {
            Icon(
                imageVector = Icons.Default.Contacts,
                contentDescription = null,
                tint = ArcCyanBright,
                modifier = Modifier.size(26.dp)
            )
        },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (choice.isBangla) "কনট্যাক্ট নির্বাচন করুন" else "Choose WhatsApp Contact",
                    style = MaterialTheme.typography.titleMedium.copy(
                        color = JarvisGoldBright,
                        fontWeight = FontWeight.Bold
                    )
                )
                Text(
                    text = if (choice.isBangla) {
                        "'${choice.recipientQuery}' নামে একাধিক নম্বর পাওয়া গেছে"
                    } else {
                        "Multiple contacts matched '${choice.recipientQuery}'"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(color = ArcCyan)
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (choice.isBangla) {
                        "মেসেজ: \"${choice.messageBody.ifBlank { "(খালি)" }}\"\nযেকোনো কনট্যাক্টে ট্যাপ করুন অথবা '১', '২' বলুন:"
                    } else {
                        "Message: \"${choice.messageBody.ifBlank { "(empty)" }}\"\nTap a contact below or say '1', '2':"
                    },
                    style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
                )
                choice.candidates.take(6).forEachIndexed { index, candidate ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = HudDeepSpace,
                        border = BorderStroke(1.dp, HudBorderCyan),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(candidate) }
                            .testTag("whatsapp_contact_option_$index")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${index + 1}. ${candidate.displayName}",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        color = HudTextPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                                Text(
                                    text = "${candidate.normalizedNumber} • ${candidate.phoneLabel}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        color = ArcCyanBright
                                    )
                                )
                            }
                            Text(
                                text = "SELECT",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = JarvisGoldBright,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                border = BorderStroke(1.dp, HudCrimsonAlert),
                modifier = Modifier.testTag("whatsapp_contact_picker_cancel")
            ) {
                Text(if (choice.isBangla) "বাতিল" else "Cancel", color = HudCrimsonAlert)
            }
        }
    )
}
