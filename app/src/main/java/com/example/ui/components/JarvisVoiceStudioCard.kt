package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.voice.EdgeTtsClient
import com.example.core.voice.ElevenLabsTtsClient
import com.example.core.voice.JarvisVoicePreset
import com.example.data.AssistantSettings
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalJarvisPalette
import java.util.Locale

private const val TEST_VOICE_EN = "System online. All modules are ready, Sir."
private const val TEST_VOICE_BN = "সিস্টেম অনলাইন স্যার। আপনার সকল মডিউল এখন সম্পূর্ণ প্রস্তুত।"

@Composable
fun JarvisVoiceStudioCard(
    settings: AssistantSettings,
    ttsEngineStatus: String,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onTestVoice: (String) -> Unit
) {
    val palette = LocalJarvisPalette.current
    var apiKeyInput by remember(settings.elevenLabsApiKey) { mutableStateOf(settings.elevenLabsApiKey) }
    var voiceIdInput by remember(settings.elevenLabsVoiceId) { mutableStateOf(settings.elevenLabsVoiceId) }
    var showApiKey by remember { mutableStateOf(false) }

    val activePreset = JarvisVoicePreset.fromVoiceId(settings.elevenLabsVoiceId)
    val isEdgeBanglaSelected = settings.ttsProvider == EdgeTtsClient.PROVIDER_EDGE_BANGLA_NEURAL
    val isAndroidNativeSelected = settings.ttsProvider == "ANDROID_NATIVE"
    val isElevenLabsSelected = !isEdgeBanglaSelected && !isAndroidNativeSelected
    val isElevenLabsArmed = isElevenLabsSelected && settings.elevenLabsApiKey.isNotBlank()
    val edgeVoiceProfile = EdgeTtsClient.resolveVoiceProfile(settings)

    HudGlassCard(accentGold = true) {
        // Header + Live Engine Mode Badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.GraphicEq,
                    contentDescription = null,
                    tint = palette.accentBright,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "VOICE ENGINE STUDIO",
                    style = MaterialTheme.typography.labelLarge.copy(color = palette.accentBright)
                )
            }
            val badgeActive = isEdgeBanglaSelected || isElevenLabsArmed
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (badgeActive) palette.statusActive.copy(alpha = 0.2f) else palette.primary.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, if (badgeActive) palette.statusActive else palette.primary),
                modifier = Modifier.testTag("voice_studio_engine_badge")
            ) {
                Text(
                    text = when {
                        isEdgeBanglaSelected -> "BANGLA NEURAL • FREE"
                        isElevenLabsArmed -> "ELEVENLABS V2"
                        isAndroidNativeSelected -> "ANDROID TTS"
                        settings.androidTtsFallbackEnabled -> "NATIVE ENABLED"
                        else -> "KEY NEEDED (TTS OFF)"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = if (badgeActive) palette.statusActive else palette.primaryBright,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = if (isEdgeBanglaSelected) {
                "Free zero-API-key Indian Bangla Neural voice (${edgeVoiceProfile.voiceName}, pitch ${edgeVoiceProfile.pitch}, rate ${edgeVoiceProfile.rate}) synced with 3D lip-sync & Arc Reactor. Silent Android TTS fallback if offline."
            } else {
                "Choose free Indian Bangla Neural (Edge TTS), ElevenLabs (${ElevenLabsTtsClient.MODEL_MULTILINGUAL_V2}), or Android TTS — auto-synced with all 7 animated models."
            },
            style = MaterialTheme.typography.bodySmall.copy(color = palette.textSecondary)
        )

        Spacer(Modifier.height(8.dp))
        // Live Active Telemetry Line
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.bgDeep,
            border = BorderStroke(1.dp, palette.borderPrimary),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "ACTIVE LINK: $ttsEngineStatus",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFamily,
                    color = palette.primaryBright
                ),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }

        Spacer(Modifier.height(10.dp))

        // Primary Voice Engine Selector: Indian Bangla Neural (Free) • ElevenLabs • Android TTS
        Text(
            text = "PRIMARY VOICE ENGINE",
            style = MaterialTheme.typography.labelMedium.copy(color = ArcCyanBright)
        )
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = isEdgeBanglaSelected,
                onClick = {
                    onUpdateSettings {
                        it.copy(ttsProvider = EdgeTtsClient.PROVIDER_EDGE_BANGLA_NEURAL)
                    }
                },
                label = { Text("Indian Bangla Neural (Free)") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = HudEmerald.copy(alpha = 0.24f),
                    selectedLabelColor = HudEmerald
                ),
                modifier = Modifier.testTag("voice_mode_edge_bangla_chip")
            )
            FilterChip(
                selected = isElevenLabsSelected,
                onClick = {
                    onUpdateSettings {
                        it.copy(
                            ttsProvider = "ELEVENLABS_CUSTOM",
                            androidTtsFallbackEnabled = false
                        )
                    }
                },
                label = { Text("ElevenLabs") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                    selectedLabelColor = palette.accentBright
                ),
                modifier = Modifier.testTag("voice_mode_elevenlabs_chip")
            )
            FilterChip(
                selected = isAndroidNativeSelected,
                onClick = {
                    onUpdateSettings {
                        it.copy(
                            ttsProvider = "ANDROID_NATIVE",
                            androidTtsFallbackEnabled = true
                        )
                    }
                },
                label = { Text("Android TTS") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = palette.primary.copy(alpha = 0.22f),
                    selectedLabelColor = palette.primaryBright
                ),
                modifier = Modifier.testTag("voice_mode_native_chip")
            )
        }

        if (isEdgeBanglaSelected) {
            Spacer(Modifier.height(6.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = HudEmerald.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, HudEmerald.copy(alpha = 0.65f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("edge_bangla_active_profile_banner")
            ) {
                Text(
                    text = "Active Neural Voice: ${edgeVoiceProfile.voiceName} (${if (edgeVoiceProfile.isFemale) "Female Theme" else "Male Theme"}) • Pitch ${edgeVoiceProfile.pitch} • Rate ${edgeVoiceProfile.rate} • Zero API Key",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = HudEmerald,
                        fontWeight = FontWeight.SemiBold
                    ),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }
        } else if (isElevenLabsSelected) {
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.androidTtsFallbackEnabled,
                    onClick = {
                        onUpdateSettings {
                            it.copy(androidTtsFallbackEnabled = !it.androidTtsFallbackEnabled)
                        }
                    },
                    label = {
                        Text(if (settings.androidTtsFallbackEnabled) "Android Fallback: ON" else "Android Fallback: OFF")
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = palette.primary.copy(alpha = 0.22f),
                        selectedLabelColor = palette.primaryBright
                    ),
                    modifier = Modifier.testTag("voice_mode_native_fallback_chip")
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // ElevenLabs API Key Input (Saved Securely in DataStore)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = apiKeyInput,
                onValueChange = { apiKeyInput = it },
                label = { Text("ElevenLabs API Key") },
                placeholder = { Text("sk_...") },
                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showApiKey = !showApiKey }) {
                        Icon(
                            imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (showApiKey) "Hide API Key" else "Show API Key",
                            tint = ArcCyanBright
                        )
                    }
                },
                singleLine = true,
                colors = studioTextFieldColors(),
                modifier = Modifier
                    .weight(1f)
                    .testTag("elevenlabs_api_key_input")
            )
            Button(
                onClick = {
                    val trimmed = apiKeyInput.trim()
                    onUpdateSettings {
                        it.copy(
                            elevenLabsApiKey = trimmed,
                            ttsProvider = if (trimmed.isNotBlank()) "ELEVENLABS_CUSTOM" else it.ttsProvider
                        )
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = JarvisGold, contentColor = HudDeepSpace),
                modifier = Modifier.testTag("save_elevenlabs_key_button")
            ) {
                Icon(Icons.Default.Check, contentDescription = "Save ElevenLabs API Key", modifier = Modifier.size(18.dp))
            }
        }

        if (settings.elevenLabsApiKey.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Key stored locally in DataStore (end-to-end HTTPS)",
                    style = MaterialTheme.typography.labelSmall.copy(color = HudEmerald)
                )
                TextButton(
                    onClick = {
                        apiKeyInput = ""
                        onUpdateSettings { it.copy(elevenLabsApiKey = "") }
                    }
                ) {
                    Text("Clear Key", color = JarvisGoldBright, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Voice Preset Selector (George, Daniel, Custom)
        Text(
            text = "VOICE PRESET SELECTOR",
            style = MaterialTheme.typography.labelMedium.copy(color = ArcCyanBright)
        )
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            JarvisVoicePreset.entries.forEach { preset ->
                FilterChip(
                    selected = activePreset == preset,
                    onClick = {
                        voiceIdInput = preset.voiceId
                        onUpdateSettings { it.copy(elevenLabsVoiceId = preset.voiceId) }
                    },
                    label = { Text(preset.displayName) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ArcCyan.copy(alpha = 0.25f),
                        selectedLabelColor = ArcCyanBright
                    ),
                    modifier = Modifier.testTag("voice_preset_${preset.name.lowercase()}")
                )
            }
            FilterChip(
                selected = activePreset == null,
                onClick = { /* Keeps custom field active */ },
                label = { Text("Custom Voice ID") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = JarvisGold.copy(alpha = 0.22f),
                    selectedLabelColor = JarvisGoldBright
                ),
                modifier = Modifier.testTag("voice_preset_custom")
            )
        }

        activePreset?.let { preset ->
            Text(
                text = preset.subtitle,
                style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
            )
        }

        Spacer(Modifier.height(6.dp))

        // Custom Voice ID Input Field
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = voiceIdInput,
                onValueChange = { voiceIdInput = it },
                label = { Text("ElevenLabs Voice ID (Preset or Custom)") },
                singleLine = true,
                colors = studioTextFieldColors(),
                modifier = Modifier
                    .weight(1f)
                    .testTag("elevenlabs_voice_id_input")
            )
            OutlinedButton(
                onClick = { onUpdateSettings { it.copy(elevenLabsVoiceId = voiceIdInput) } },
                border = BorderStroke(1.dp, ArcCyan),
                modifier = Modifier.testTag("apply_voice_id_button")
            ) {
                Text("Apply", color = ArcCyanBright)
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "Tuned Profile: stability 0.55 • similarity 0.80 • style 0.35 • speaker_boost ON",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFamily,
                color = HudTextSecondary
            )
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
                        text = "Iron Man Helmet HUD Equalizer + subtle room reverb + live Arc Reactor & lip-sync waveform.",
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

        Spacer(Modifier.height(10.dp))

        // Native Fallback Pitch & Speed Tuning
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "NATIVE FALLBACK TUNING",
                style = MaterialTheme.typography.labelMedium.copy(color = HudTextSecondary)
            )
            TextButton(
                onClick = {
                    onUpdateSettings { it.copy(ttsPitch = 0.85f, ttsSpeed = 0.95f) }
                }
            ) {
                Icon(Icons.Default.RestartAlt, contentDescription = null, tint = ArcCyanBright, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("JARVIS Default (0.85 / 0.95)", color = ArcCyanBright, style = MaterialTheme.typography.labelSmall)
            }
        }

        Text(
            text = String.format(Locale.US, "Fallback Pitch: %.2fx (Deep British JARVIS: 0.85x)", settings.ttsPitch),
            style = MaterialTheme.typography.labelSmall.copy(color = HudTextPrimary)
        )
        Slider(
            value = settings.ttsPitch,
            onValueChange = { v -> onUpdateSettings { it.copy(ttsPitch = v) } },
            valueRange = 0.6f..1.4f,
            colors = SliderDefaults.colors(thumbColor = JarvisGold, activeTrackColor = ArcCyan)
        )

        Text(
            text = String.format(Locale.US, "Fallback Speech Rate: %.2fx (Calm Cadence: 0.95x)", settings.ttsSpeed),
            style = MaterialTheme.typography.labelSmall.copy(color = HudTextPrimary)
        )
        Slider(
            value = settings.ttsSpeed,
            onValueChange = { v -> onUpdateSettings { it.copy(ttsSpeed = v) } },
            valueRange = 0.6f..1.4f,
            colors = SliderDefaults.colors(thumbColor = JarvisGold, activeTrackColor = ArcCyan)
        )

        Spacer(Modifier.height(6.dp))

        // Test JARVIS Voice Button + Quick Bangla Test
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { onTestVoice(TEST_VOICE_EN) },
                colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                modifier = Modifier
                    .weight(1.4f)
                    .testTag("test_jarvis_voice_button")
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Test JARVIS Voice", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = { onTestVoice(TEST_VOICE_BN) },
                border = BorderStroke(1.dp, JarvisGold),
                modifier = Modifier
                    .weight(0.9f)
                    .testTag("test_jarvis_voice_bn_button")
            ) {
                Text("বাংলা টেস্ট", color = JarvisGoldBright, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun studioTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ArcCyan,
    unfocusedBorderColor = HudBorderCyan,
    focusedLabelColor = ArcCyanBright,
    unfocusedLabelColor = HudTextSecondary,
    cursorColor = ArcCyanBright,
    focusedTextColor = HudTextPrimary,
    unfocusedTextColor = HudTextPrimary
)
