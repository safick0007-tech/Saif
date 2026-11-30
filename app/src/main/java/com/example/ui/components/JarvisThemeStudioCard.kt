package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AssistantSettings
import com.example.ui.theme.JarvisModelGender
import com.example.ui.theme.JarvisThemeModel
import com.example.ui.theme.JarvisVoiceMode
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalJarvisPalette
import com.example.ui.theme.OrbitronFamily
import java.util.Locale

/**
 * Unified 7-Model Animated Theme Studio + ElevenLabs Voice Mode & Custom Voice ID Controller +
 * Live Caption Size Slider + Instant HUD Test Voice Launcher.
 */
@Composable
fun JarvisThemeStudioCard(
    settings: AssistantSettings,
    ttsEngineStatus: String,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onTestVoiceOnHud: (String) -> Unit
) {
    val palette = LocalJarvisPalette.current
    val activeModel = JarvisThemeModel.fromId(settings.selectedThemeModelId)
    val activeVoiceMode = JarvisVoiceMode.fromId(settings.voiceGenderMode)
    val effectiveVoiceId = JarvisThemeModel.resolveEffectiveVoiceId(settings)

    var customMaleId by remember(settings.customMaleVoiceId) { mutableStateOf(settings.customMaleVoiceId) }
    var customFemaleId by remember(settings.customFemaleVoiceId) { mutableStateOf(settings.customFemaleVoiceId) }
    var activeDirectId by remember(settings.elevenLabsVoiceId) { mutableStateOf(settings.elevenLabsVoiceId) }

    val captionSizeSp = settings.holographicCaptionSizeSp.coerceIn(11f, 16f)
    val captionTier = when {
        captionSizeSp <= 12.2f -> "Small"
        captionSizeSp >= 14.6f -> "Medium"
        else -> "Balanced"
    }

    HudGlassCard(accentGold = true) {
        // Title Header + Active Model Pill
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
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = palette.primaryBright,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "JARVIS MODELS & THEMES",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = OrbitronFamily,
                        color = palette.primaryBright
                    )
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = palette.primary.copy(alpha = 0.20f),
                border = BorderStroke(1.dp, palette.primary),
                modifier = Modifier.testTag("active_theme_model_badge")
            ) {
                Text(
                    text = "${activeModel.displayName.uppercase()} • ${activeModel.gender.label}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = palette.primaryBright,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    ),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "Switch live animated HUD models (3 Male + 4 Female) with real-time lip-sync, flowing holographic hair physics, and auto-matched ElevenLabs v2 voices.",
            style = MaterialTheme.typography.bodySmall.copy(color = palette.textSecondary)
        )

        Spacer(Modifier.height(10.dp))

        // 7-Model Animated Theme Picker (Horizontal Scroll Cards + Clear Swatches)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            JarvisThemeModel.entries.forEach { model ->
                val isSelected = model == activeModel
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) model.swatchPrimary.copy(alpha = 0.22f) else palette.panelDark.copy(alpha = 0.92f),
                    border = BorderStroke(
                        width = if (isSelected) 1.6.dp else 1.dp,
                        color = if (isSelected) model.swatchPrimary else palette.borderPrimary
                    ),
                    modifier = Modifier
                        .width(146.dp)
                        .testTag("theme_model_${model.id.lowercase()}")
                        .clickable {
                            activeDirectId = model.defaultElevenLabsVoiceId
                            onUpdateSettings {
                                it.copy(
                                    selectedThemeModelId = model.id,
                                    elevenLabsVoiceId = model.defaultElevenLabsVoiceId
                                )
                            }
                        }
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Dual glowing color orb swatch
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(model.swatchPrimary, model.swatchAccent)
                                        )
                                    )
                                    .border(1.2.dp, Color.White.copy(alpha = 0.75f), CircleShape)
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (model.gender == JarvisModelGender.FEMALE) {
                                    model.swatchPrimary.copy(alpha = 0.22f)
                                } else {
                                    model.swatchAccent.copy(alpha = 0.20f)
                                }
                            ) {
                                Text(
                                    text = model.gender.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (model.gender == JarvisModelGender.FEMALE) model.swatchPrimary else model.swatchAccent
                                    ),
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = model.displayName,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    color = palette.textPrimary,
                                    fontWeight = FontWeight.Bold
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Selected theme",
                                    tint = model.swatchPrimary,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }

                        Text(
                            text = model.tagline,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = palette.textSecondary,
                                fontSize = 10.sp
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Active Model ElevenLabs Voice Telemetry Bar
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.bgDeep,
            border = BorderStroke(1.dp, palette.borderPrimary),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                Text(
                    text = "VOICE: ${activeModel.voiceDescription}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = palette.primaryBright,
                        fontWeight = FontWeight.SemiBold
                    )
                )
                Text(
                    text = "ID: $effectiveVoiceId • MODE: ${activeVoiceMode.label} • $ttsEngineStatus",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        color = palette.textSecondary,
                        fontSize = 10.sp
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Voice Mode Toggle (Auto Match Theme | Male | Female)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.RecordVoiceOver,
                contentDescription = null,
                tint = palette.accentBright,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "ELEVENLABS VOICE MODE",
                style = MaterialTheme.typography.labelMedium.copy(color = palette.accentBright)
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            JarvisVoiceMode.entries.forEach { mode ->
                FilterChip(
                    selected = activeVoiceMode == mode,
                    onClick = { onUpdateSettings { it.copy(voiceGenderMode = mode.id) } },
                    label = { Text(mode.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = palette.primary.copy(alpha = 0.24f),
                        selectedLabelColor = palette.primaryBright
                    ),
                    modifier = Modifier.testTag("voice_gender_mode_${mode.id.lowercase()}")
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // Editable Custom ElevenLabs Voice IDs
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = activeDirectId,
                onValueChange = { activeDirectId = it },
                label = { Text("Active Model ElevenLabs Voice ID") },
                singleLine = true,
                colors = themeStudioTextFieldColors(),
                modifier = Modifier
                    .weight(1f)
                    .testTag("theme_studio_active_voice_id_input")
            )
            OutlinedButton(
                onClick = {
                    onUpdateSettings { it.copy(elevenLabsVoiceId = activeDirectId.trim()) }
                },
                border = BorderStroke(1.dp, palette.primary),
                modifier = Modifier.testTag("theme_studio_apply_active_voice_btn")
            ) {
                Text("Set", color = palette.primaryBright)
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = customMaleId,
                onValueChange = {
                    customMaleId = it
                    onUpdateSettings { s -> s.copy(customMaleVoiceId = it.trim()) }
                },
                label = { Text("Custom Male Voice ID") },
                placeholder = { Text("Optional") },
                singleLine = true,
                colors = themeStudioTextFieldColors(),
                modifier = Modifier
                    .weight(1f)
                    .testTag("custom_male_voice_id_input")
            )
            OutlinedTextField(
                value = customFemaleId,
                onValueChange = {
                    customFemaleId = it
                    onUpdateSettings { s -> s.copy(customFemaleVoiceId = it.trim()) }
                },
                label = { Text("Custom Female Voice ID") },
                placeholder = { Text("Optional") },
                singleLine = true,
                colors = themeStudioTextFieldColors(),
                modifier = Modifier
                    .weight(1f)
                    .testTag("custom_female_voice_id_input")
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Built-in Android Google TTS Fallback (${if (settings.androidTtsFallbackEnabled) "ON" else "OFF"})",
                style = MaterialTheme.typography.labelSmall.copy(color = palette.textSecondary),
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = settings.androidTtsFallbackEnabled,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(androidTtsFallbackEnabled = enabled) }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = palette.bgDeep,
                    checkedTrackColor = palette.primary
                ),
                modifier = Modifier.testTag("android_tts_fallback_switch")
            )
        }

        // Caption Font Size Slider synced directly inside Theme Studio
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Caption Font Size: $captionTier (${String.format(Locale.US, "%.1f", captionSizeSp)} sp)",
                style = MaterialTheme.typography.labelMedium.copy(color = palette.accentBright)
            )
            TextButton(
                onClick = {
                    activeDirectId = activeModel.defaultElevenLabsVoiceId
                    customMaleId = ""
                    customFemaleId = ""
                    onUpdateSettings {
                        it.copy(
                            elevenLabsVoiceId = activeModel.defaultElevenLabsVoiceId,
                            customMaleVoiceId = "",
                            customFemaleVoiceId = "",
                            voiceGenderMode = JarvisVoiceMode.AUTO.id
                        )
                    }
                }
            ) {
                Icon(Icons.Default.RestartAlt, contentDescription = null, tint = palette.primaryBright, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(3.dp))
                Text("Reset Voice", color = palette.primaryBright, style = MaterialTheme.typography.labelSmall)
            }
        }
        Slider(
            value = captionSizeSp,
            onValueChange = { next ->
                onUpdateSettings { it.copy(holographicCaptionSizeSp = next.coerceIn(11f, 16f)) }
            },
            valueRange = 11f..16f,
            steps = 9,
            colors = SliderDefaults.colors(
                thumbColor = palette.accentBright,
                activeTrackColor = palette.primary,
                inactiveTrackColor = palette.borderPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("theme_studio_caption_size_slider")
        )

        Spacer(Modifier.height(4.dp))

        // Test Voice Button (Jumps to HUD so user watches Live Lip-Sync + Flowing Hair + Curved Arch Captions!)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    val sample = if (settings.languageMode == "EN") {
                        "${activeModel.displayName} protocol online. All systems ready, Sir."
                    } else {
                        "${activeModel.displayName} মডেল অনলাইন স্যার। আপনার সকল সিস্টেম সম্পূর্ণ প্রস্তুত।"
                    }
                    onTestVoiceOnHud(sample)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.primary,
                    contentColor = palette.bgDeep
                ),
                modifier = Modifier
                    .weight(1.4f)
                    .testTag("theme_studio_test_voice_button")
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Test Voice & Lip-Sync", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = {
                    onTestVoiceOnHud("Hello Sir, ${activeModel.displayName} ElevenLabs voice and holographic animation are active.")
                },
                border = BorderStroke(1.dp, palette.accent),
                modifier = Modifier
                    .weight(0.85f)
                    .testTag("theme_studio_test_voice_en_button")
            ) {
                Text("EN Test", color = palette.accentBright, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun themeStudioTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = LocalJarvisPalette.current.primary,
    unfocusedBorderColor = LocalJarvisPalette.current.borderPrimary,
    focusedLabelColor = LocalJarvisPalette.current.primaryBright,
    unfocusedLabelColor = LocalJarvisPalette.current.textSecondary,
    cursorColor = LocalJarvisPalette.current.primaryBright,
    focusedTextColor = LocalJarvisPalette.current.textPrimary,
    unfocusedTextColor = LocalJarvisPalette.current.textPrimary
)
