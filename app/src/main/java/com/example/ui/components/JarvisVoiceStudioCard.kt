package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.ai.FirebaseSafeGuard
import com.example.core.voice.AssistantPersonality
import com.example.core.voice.GeminiStudioVoice
import com.example.data.AssistantSettings
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudPanelDark
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright
import com.example.ui.theme.JarvisThemeModel
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalJarvisPalette
import com.example.ui.theme.OrbitronFamily

/**
 * Clean "GEMINI STUDIO VOICE ENGINE" Control Card powered exclusively by the user's
 * existing saved Direct Gemini API Key (zero extra key needed for voice).
 *
 * Includes:
 * - Active 7-Theme mapped Gemini voice readout
 * - Manual Voice Override dropdown (Auto Match Theme + all 10 Gemini native voices)
 * - Personality / Tone selector (Friendly, Funny, Companion, Normal, Professional)
 * - Cinematic JARVIS Helmet HUD Audio FX toggle
 * - Built-in Android Google TTS Fallback switch (OFF by default)
 * - Bengali "Test Voice & Lip-Sync" button
 */
@Composable
fun JarvisVoiceStudioCard(
    settings: AssistantSettings,
    ttsEngineStatus: String,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onTestVoice: (String) -> Unit,
    onToggleGirlfriendMode: (Boolean) -> Unit = {}
) {
    val palette = LocalJarvisPalette.current
    val activeModel = JarvisThemeModel.fromId(settings.selectedThemeModelId)
    val effectiveVoiceName = JarvisThemeModel.resolveEffectiveGeminiVoice(settings)
    val activePersonality = AssistantPersonality.fromId(settings.assistantPersonality)
    val hasGeminiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(settings.geminiApiKey).isNotBlank()

    var voiceDropdownExpanded by remember { mutableStateOf(false) }

    HudGlassCard(accentGold = true) {
        // Header + Active Gemini Voice Badge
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
                    imageVector = Icons.Default.GraphicEq,
                    contentDescription = null,
                    tint = palette.accentBright,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "GEMINI STUDIO VOICE ENGINE",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = OrbitronFamily,
                        color = palette.accentBright
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(6.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (hasGeminiKey) HudEmerald.copy(alpha = 0.20f) else JarvisGold.copy(alpha = 0.18f),
                border = BorderStroke(1.dp, if (hasGeminiKey) HudEmerald else JarvisGold),
                modifier = Modifier.testTag("voice_studio_engine_badge")
            ) {
                Text(
                    text = if (hasGeminiKey) "GEMINI • ${effectiveVoiceName.uppercase()}" else "GEMINI KEY NEEDED",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = if (hasGeminiKey) HudEmerald else JarvisGoldBright,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    ),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "Powered directly by your saved Gemini API Key — zero extra voice key needed. Auto-maps all 7 animated HUD themes to expressive Gemini native voices synced with 3D lip-sync & Live Soul Mode.",
            style = MaterialTheme.typography.bodySmall.copy(color = palette.textSecondary)
        )

        Spacer(Modifier.height(8.dp))

        // Live Telemetry & Active Theme Voice Card
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.bgDeep,
            border = BorderStroke(1.dp, palette.borderPrimary),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "ACTIVE LINK: $ttsEngineStatus",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        color = palette.primaryBright
                    )
                )
                Text(
                    text = "${activeModel.displayName} → $effectiveVoiceName (${GeminiStudioVoice.descriptionFor(effectiveVoiceName)})",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = palette.textSecondary,
                        fontSize = 10.5.sp
                    )
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Manual Voice Override Dropdown (Auto Match Theme + All 10 Voices)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = ArcCyanBright,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "VOICE OVERRIDE (10 GEMINI VOICES)",
                style = MaterialTheme.typography.labelMedium.copy(color = ArcCyanBright)
            )
        }
        Spacer(Modifier.height(5.dp))

        Box(modifier = Modifier.fillMaxWidth()) {
            val isAuto = settings.geminiVoiceOverride.isBlank()
            val selectedLabel = if (isAuto) {
                "Auto Match Theme (${activeModel.defaultGeminiVoiceName} — ${activeModel.displayName})"
            } else {
                val matched = GeminiStudioVoice.fromName(settings.geminiVoiceOverride)
                if (matched != null) {
                    "${matched.voiceName} (${matched.genderLabel}) — ${matched.description}"
                } else {
                    settings.geminiVoiceOverride
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = HudDeepSpace,
                border = BorderStroke(1.dp, if (isAuto) HudBorderCyan else JarvisGold),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("gemini_voice_override_dropdown")
                    .clickable { voiceDropdownExpanded = true }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = selectedLabel,
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = HudTextPrimary,
                            fontWeight = FontWeight.SemiBold
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = "Select Gemini voice",
                        tint = ArcCyanBright
                    )
                }
            }

            DropdownMenu(
                expanded = voiceDropdownExpanded,
                onDismissRequest = { voiceDropdownExpanded = false },
                modifier = Modifier
                    .fillMaxWidth(0.86f)
                    .background(HudPanelDark)
            ) {
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = "Auto Match Theme (${activeModel.defaultGeminiVoiceName})",
                                color = if (isAuto) HudEmerald else HudTextPrimary,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = "Automatically switches voice when changing HUD themes",
                                color = HudTextSecondary,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    },
                    trailingIcon = {
                        if (isAuto) {
                            Icon(Icons.Default.Check, contentDescription = null, tint = HudEmerald, modifier = Modifier.size(16.dp))
                        }
                    },
                    onClick = {
                        voiceDropdownExpanded = false
                        onUpdateSettings {
                            it.copy(
                                geminiVoiceOverride = "",
                                ttsProvider = "GEMINI_STUDIO",
                                liveSoulVoicePreset = activeModel.defaultGeminiVoiceName
                            )
                        }
                    }
                )

                GeminiStudioVoice.entries.forEach { voice ->
                    val isSelected = settings.geminiVoiceOverride.equals(voice.voiceName, ignoreCase = true)
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(
                                    text = "${voice.voiceName} (${voice.genderLabel})",
                                    color = if (isSelected) JarvisGoldBright else HudTextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    text = voice.description,
                                    color = HudTextSecondary,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        },
                        trailingIcon = {
                            if (isSelected) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = JarvisGoldBright, modifier = Modifier.size(16.dp))
                            }
                        },
                        onClick = {
                            voiceDropdownExpanded = false
                            onUpdateSettings {
                                it.copy(
                                    geminiVoiceOverride = voice.voiceName,
                                    ttsProvider = "GEMINI_STUDIO",
                                    liveSoulVoicePreset = voice.voiceName
                                )
                            }
                        },
                        modifier = Modifier.testTag("gemini_voice_option_${voice.voiceName.lowercase()}")
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Personality / Tone Selector (Friendly, Funny, Companion, Normal, Professional)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Psychology,
                contentDescription = null,
                tint = JarvisGoldBright,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "PERSONALITY / TONE (${activePersonality.displayName.uppercase()})",
                style = MaterialTheme.typography.labelMedium.copy(color = JarvisGoldBright)
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AssistantPersonality.entries.forEach { personality ->
                val selected = personality == activePersonality
                FilterChip(
                    selected = selected,
                    onClick = {
                        if (personality == AssistantPersonality.GIRLFRIEND) {
                            onToggleGirlfriendMode(true)
                        } else {
                            onUpdateSettings { it.copy(assistantPersonality = personality.id) }
                        }
                    },
                    label = { Text(personality.displayName) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = JarvisGold.copy(alpha = 0.24f),
                        selectedLabelColor = JarvisGoldBright
                    ),
                    modifier = Modifier.testTag("personality_chip_${personality.id.lowercase()}")
                )
            }
        }
        Text(
            text = activePersonality.chatDirective,
            style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
        )

        Spacer(Modifier.height(10.dp))

        // Sci-Fi HUD Audio Effect Filter Toggle
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = HudDeepSpace,
            border = BorderStroke(
                1.dp,
                if (settings.cinematicFilterEnabled) ArcCyan else HudBorderCyan
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cinematic JARVIS Filter",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = if (settings.cinematicFilterEnabled) ArcCyanBright else HudTextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                    Text(
                        text = "Helmet HUD Equalizer + subtle room presence + live Arc Reactor & 3D lip-sync waveform.",
                        style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = settings.cinematicFilterEnabled,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(cinematicFilterEnabled = enabled) }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = HudDeepSpace,
                        checkedTrackColor = ArcCyan
                    ),
                    modifier = Modifier.testTag("cinematic_jarvis_filter_switch")
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // Built-in Android Google TTS Fallback Switch (OFF by default — strict error banner when OFF)
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = HudDeepSpace,
            border = BorderStroke(
                1.dp,
                if (settings.androidTtsFallbackEnabled) JarvisGold else HudBorderCyan
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Built-in Android Google TTS Fallback (${if (settings.androidTtsFallbackEnabled) "ON" else "OFF"})",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = if (settings.androidTtsFallbackEnabled) JarvisGoldBright else HudTextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                    Text(
                        text = if (settings.androidTtsFallbackEnabled) {
                            "Falls back to Android TTS if Gemini TTS encounters an error."
                        } else {
                            "Recommended OFF: Never uses robotic Android TTS; displays exact Gemini HTTP error on HUD if TTS fails."
                        },
                        style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = settings.androidTtsFallbackEnabled,
                    onCheckedChange = { enabled ->
                        onUpdateSettings { it.copy(androidTtsFallbackEnabled = enabled) }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = HudDeepSpace,
                        checkedTrackColor = JarvisGold
                    ),
                    modifier = Modifier.testTag("android_tts_fallback_switch")
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Bengali Test Voice & Lip-Sync Button + Quick EN Test
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    val sampleBn = if (activePersonality == AssistantPersonality.GIRLFRIEND) {
                        "এই জান, শোনো না! আমি তোমার পাশে আছি — বলো তো আজ তোমার দিনটা কেমন কাটলো? ঠিকমতো খেয়েছো তো?"
                    } else {
                        "নমস্কার স্যার, আমি ${activeModel.displayName}। আমার জেমিনি ভয়েস $effectiveVoiceName এবং থ্রিডি লিপ-সিঙ্ক এখন সম্পূর্ণ প্রস্তুত।"
                    }
                    onTestVoice(sampleBn)
                },
                colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                modifier = Modifier
                    .weight(1.45f)
                    .testTag("test_jarvis_voice_button")
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Test Voice & Lip-Sync", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = {
                    val sampleEn = if (activePersonality == AssistantPersonality.GIRLFRIEND) {
                        "Hey love, I'm right here with you! Tell me how your day is going and don't forget to smile for me."
                    } else {
                        "System online, Sir. ${activeModel.displayName} with Gemini Studio voice $effectiveVoiceName is ready."
                    }
                    onTestVoice(sampleEn)
                },
                border = BorderStroke(1.dp, JarvisGold),
                modifier = Modifier
                    .weight(0.8f)
                    .testTag("test_jarvis_voice_en_button")
            ) {
                Text("EN Test", color = JarvisGoldBright, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
