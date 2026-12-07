package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.voice.GeminiStudioVoice
import com.example.data.AssistantSettings
import com.example.ui.theme.JarvisModelGender
import com.example.ui.theme.JarvisThemeModel
import com.example.ui.theme.JarvisVoiceMode
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalJarvisPalette
import com.example.ui.theme.OrbitronFamily
import java.util.Locale

/**
 * Unified 7-Model Animated Theme Studio + Auto-Matched Gemini Studio Voice Mapping +
 * Live Caption Size Slider + Instant HUD Test Voice & Lip-Sync Launcher.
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
    val effectiveVoiceName = JarvisThemeModel.resolveEffectiveGeminiVoice(settings)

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
            text = "Switch live animated HUD models (3 Male + 4 Female) with real-time 3D lip-sync, flowing holographic hair physics, and auto-matched Gemini Studio native voices.",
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
                            onUpdateSettings {
                                it.copy(
                                    selectedThemeModelId = model.id,
                                    geminiVoiceOverride = "",
                                    voiceGenderMode = JarvisVoiceMode.AUTO.id,
                                    liveSoulVoicePreset = model.defaultGeminiVoiceName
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
                            // Exact uploaded Arc Reactor circular thumbnail preview (or glowing dual-orb swatch)
                            val reactorThumbRes = ThemeArtworkCache.reactorDrawableRes(model)
                            if (reactorThumbRes != null) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black)
                                        .border(
                                            width = if (isSelected) 1.6.dp else 1.2.dp,
                                            color = if (isSelected) model.swatchPrimary else model.swatchPrimary.copy(alpha = 0.70f),
                                            shape = CircleShape
                                        )
                                ) {
                                    Image(
                                        painter = painterResource(id = reactorThumbRes),
                                        contentDescription = model.displayName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(
                                            Brush.radialGradient(
                                                listOf(Color.White, model.swatchPrimary, model.swatchAccent, Color.Black)
                                            )
                                        )
                                        .border(1.2.dp, Color.White.copy(alpha = 0.75f), CircleShape)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (model.gender == JarvisModelGender.FEMALE) {
                                    model.swatchPrimary.copy(alpha = 0.22f)
                                } else {
                                    model.swatchAccent.copy(alpha = 0.20f)
                                }
                            ) {
                                Text(
                                    text = "${model.gender.label} • ${model.defaultGeminiVoiceName}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (model.gender == JarvisModelGender.FEMALE) model.swatchPrimary else model.swatchAccent
                                    ),
                                    maxLines = 1,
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

        // Active Model Gemini Studio Voice Telemetry Bar
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.bgDeep,
            border = BorderStroke(1.dp, palette.borderPrimary),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                Text(
                    text = "MAPPED GEMINI VOICE: $effectiveVoiceName — ${GeminiStudioVoice.descriptionFor(effectiveVoiceName)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = palette.primaryBright,
                        fontWeight = FontWeight.SemiBold
                    )
                )
                Text(
                    text = "MODE: ${activeVoiceMode.label}${if (settings.geminiVoiceOverride.isNotBlank()) " (Manual Override)" else " (Theme Auto)"} • $ttsEngineStatus",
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

        // Voice Match Mode Toggle (Auto Match Theme | Male | Female)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.RecordVoiceOver,
                contentDescription = null,
                tint = palette.accentBright,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "THEME VOICE MATCHING",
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
                    onClick = {
                        onUpdateSettings {
                            it.copy(
                                voiceGenderMode = mode.id,
                                geminiVoiceOverride = ""
                            )
                        }
                    },
                    label = { Text(mode.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = palette.primary.copy(alpha = 0.24f),
                        selectedLabelColor = palette.primaryBright
                    ),
                    modifier = Modifier.testTag("voice_gender_mode_${mode.id.lowercase()}")
                )
            }
        }

        Spacer(Modifier.height(6.dp))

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
                    onUpdateSettings {
                        it.copy(
                            geminiVoiceOverride = "",
                            voiceGenderMode = JarvisVoiceMode.AUTO.id,
                            liveSoulVoicePreset = activeModel.defaultGeminiVoiceName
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

        // Test Voice & Lip-Sync Button (Jumps to HUD so user watches Live Lip-Sync + Flowing Hair + Curved Arch Captions!)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    val sample = "নমস্কার স্যার, আমি ${activeModel.displayName}। আমার জেমিনি ভয়েস এবং থ্রিডি লিপ-সিঙ্ক এখন সম্পূর্ণ প্রস্তুত।"
                    onTestVoiceOnHud(sample)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.primary,
                    contentColor = palette.bgDeep
                ),
                modifier = Modifier
                    .weight(1.45f)
                    .testTag("theme_studio_test_voice_button")
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Test Voice & Lip-Sync", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = {
                    onTestVoiceOnHud("Hello Sir, ${activeModel.displayName} Gemini Studio voice and holographic lip-sync are online.")
                },
                border = BorderStroke(1.dp, palette.accent),
                modifier = Modifier
                    .weight(0.8f)
                    .testTag("theme_studio_test_voice_en_button")
            ) {
                Text("EN Test", color = palette.accentBright, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
