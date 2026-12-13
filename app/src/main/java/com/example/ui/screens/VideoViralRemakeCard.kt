package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.ytstudio.VideoCriticReport
import com.example.core.ytstudio.VideoViralRemakePack
import com.example.ui.components.HudGlassCard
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

/**
 * Prominent CTA card shown right inside Video Review so the creator can turn ANY analyzed video
 * into a brand-new, higher-view viral script + external AI video prompt pack (Veo/Sora/Kling/Runway/Pika).
 */
@Composable
internal fun ViralRemakeCtaCard(
    report: VideoCriticReport,
    isGenerating: Boolean,
    hasRemakeReady: Boolean,
    onGenerateRemake: () -> Unit
) {
    val targetEstimate = (report.overallScore + 22).coerceIn(88, 97)
    HudGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("yt_critic_remake_cta_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        imageVector = Icons.Default.MovieCreation,
                        contentDescription = "Viral Remake Prompt",
                        tint = JarvisGold,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "🚀 নতুন ভাইরাল প্রম্পট ও স্ক্রিপ্ট (ভিউ বুস্টার)",
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = JarvisGold,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = HudEmerald.copy(alpha = 0.16f),
                    border = BorderStroke(0.8.dp, HudEmerald)
                ) {
                    Text(
                        text = "${report.overallScore}% → $targetEstimate%+",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = HudEmerald,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        ),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
            }

            Text(
                text = "এই ভিডিওর ভুলগুলো ঠিক করে আরও বেশি ভিউ পেতে Jarvis নতুন করে সাজানো বাংলা স্ক্রিপ্ট ও ইংরেজি AI ভিডিও প্রম্পট (Veo 3 / Sora / Kling / Runway / Pika) লিখে দেবে — যেন আপনি অন্য জায়গা থেকে একদম নতুন ভাইরাল ভিডিও বানাতে পারেন।",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = HudTextSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp
                )
            )

            Button(
                onClick = onGenerateRemake,
                enabled = !isGenerating,
                colors = ButtonDefaults.buttonColors(
                    containerColor = JarvisGold,
                    contentColor = HudDeepSpace
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("yt_critic_generate_remake_button")
            ) {
                if (isGenerating) {
                    CircularProgressIndicator(
                        color = HudDeepSpace,
                        strokeWidth = 2.4.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "নতুন ভাইরাল প্রম্পট ও স্ক্রিপ্ট সাজানো হচ্ছে...",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (hasRemakeReady) {
                            "আবার নতুন ভাইরাল প্রম্পট ও স্ক্রিপ্ট সাজান"
                        } else {
                            "✨ নতুন ভাইরাল প্রম্পট ও স্ক্রিপ্ট সাজিয়ে দিন"
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp
                    )
                }
            }
        }
    }
}

/**
 * Full ready-to-copy Viral Remake Pack showing projected score & view boost,
 * rewritten Bengali script, master AI video prompt, scene-by-scene prompts,
 * thumbnail prompt, editing tips, and 1-tap Copy All!
 */
@Composable
internal fun VideoViralRemakeResultSection(
    remake: VideoViralRemakePack,
    onOpenInBlueprintTab: (VideoViralRemakePack) -> Unit,
    onSpeakText: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var copiedAll by remember(remake) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 1. Score Upgrade & View-Boost Forecast Header
        HudGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("yt_remake_summary_card")
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            imageVector = Icons.Default.TrendingUp,
                            contentDescription = "Projected View Boost",
                            tint = HudEmerald,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "✨ ভাইরাল রিমেক প্রম্পট প্যাক রেডি!",
                            style = MaterialTheme.typography.titleSmall.copy(
                                color = HudEmerald,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                    OutlinedButton(
                        onClick = { onSpeakText(remake.voiceSummaryBn) },
                        border = BorderStroke(1.dp, ArcCyan),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = "Listen to remake summary",
                            tint = ArcCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("শুনুন", color = ArcCyan, fontSize = 11.sp)
                    }
                }

                // Visual Score Comparison Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(HudDeepSpace.copy(alpha = 0.85f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "আগের ভিডিও স্কোর",
                            style = MaterialTheme.typography.labelSmall.copy(color = HudTextMuted, fontSize = 10.sp)
                        )
                        Text(
                            text = "${remake.originalScore}/100",
                            style = MaterialTheme.typography.titleMedium.copy(
                                color = JarvisGold,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = "Upgraded to",
                        tint = HudEmerald,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "নতুন রিমেক লক্ষ্য",
                            style = MaterialTheme.typography.labelSmall.copy(color = HudTextMuted, fontSize = 10.sp)
                        )
                        Text(
                            text = "${remake.projectedViralScore}/100",
                            style = MaterialTheme.typography.titleMedium.copy(
                                color = HudEmerald,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }

                // View Boost Pill
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = HudEmerald.copy(alpha = 0.14f),
                    border = BorderStroke(0.9.dp, HudEmerald.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "📈 ভিউ বৃদ্ধির সম্ভাবনা: ${remake.estimatedViewBoostBn}",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = HudEmerald,
                            fontWeight = FontWeight.Bold
                        ),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }

                if (remake.videoConceptTitleBn.isNotBlank()) {
                    Text(
                        text = "🎯 নতুন শিরোনাম: ${remake.videoConceptTitleBn}",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = HudTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }

                if (remake.whyMoreViewsBn.isNotBlank()) {
                    Text(
                        text = remake.whyMoreViewsBn,
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = HudTextSecondary,
                            lineHeight = 18.sp
                        )
                    )
                }

                // 1-Tap Copy Entire Remake Pack
                Button(
                    onClick = {
                        clipboard.setText(AnnotatedString(remake.buildCopyAllText()))
                        copiedAll = true
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (copiedAll) HudEmerald else ArcCyan,
                        contentColor = HudDeepSpace
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("yt_remake_copy_all_button")
                ) {
                    Icon(
                        imageVector = if (copiedAll) Icons.Default.CheckCircle else Icons.Default.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (copiedAll) {
                            "✅ সম্পূর্ণ স্ক্রিপ্ট ও প্রম্পট কপি হয়েছে!"
                        } else {
                            "📋 সম্পূর্ণ স্ক্রিপ্ট ও সব AI প্রম্পট একসাথে কপি করুন"
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
        }

        // 2. Killer 3-Second Viral Hook + Rewritten Timestamped Script (Bengali)
        if (remake.viralHook3SecBn.isNotBlank() || remake.fullRemakeScriptBn.isNotBlank()) {
            val scriptBlock = buildString {
                if (remake.viralHook3SecBn.isNotBlank()) {
                    append("⚡ প্রথম ৩ সেকেন্ডের নতুন হুক:\n${remake.viralHook3SecBn}\n\n")
                }
                append("📜 নতুন সাজানো সম্পূর্ণ স্ক্রিপ্ট (ভয়েসওভার):\n${remake.fullRemakeScriptBn}")
            }.trim()

            CopyableStudioSectionCard(
                title = "📜 নতুন সাজানো বাংলা স্ক্রিপ্ট ও ৩-সেকেন্ড হুক",
                accent = JarvisGold,
                body = scriptBlock,
                onCopy = { clipboard.setText(AnnotatedString(scriptBlock)) },
                onSpeak = { onSpeakText("${remake.viralHook3SecBn}। ${remake.fullRemakeScriptBn}") }
            )
        }

        // 3. Master Single-Paste English AI Video Prompt
        if (remake.masterAiVideoPrompt.isNotBlank()) {
            CopyableStudioSectionCard(
                title = "🎬 মাস্টার AI ভিডিও প্রম্পট (Veo 3 / Sora / Kling / Runway / Pika)",
                accent = ArcCyan,
                body = remake.masterAiVideoPrompt,
                onCopy = { clipboard.setText(AnnotatedString(remake.masterAiVideoPrompt)) }
            )
        }

        // 4. Scene-by-Scene Individual Copyable Prompts
        if (remake.sceneByScenePrompts.isNotEmpty()) {
            HudGlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("yt_remake_scenes_card")
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "🎞️ দৃশ্য অনুযায়ী শট-বাই-শট AI প্রম্পট (প্রতিটি আলাদা কপি করুন)",
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = ArcCyanBright,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    remake.sceneByScenePrompts.forEachIndexed { idx, scenePrompt ->
                        ScenePromptRowItem(
                            index = idx + 1,
                            promptText = scenePrompt,
                            onCopy = { clipboard.setText(AnnotatedString(scenePrompt)) }
                        )
                    }
                }
            }
        }

        // 5. Thumbnail Prompt + BGM/Editing Tips
        if (remake.thumbnailPrompt.isNotBlank() || remake.bgmAndEditingTipsBn.isNotBlank()) {
            val polishBlock = buildString {
                if (remake.thumbnailPrompt.isNotBlank()) {
                    append("🖼️ হাই-CTR থাম্বনেইল AI প্রম্পট:\n${remake.thumbnailPrompt}\n\n")
                }
                if (remake.bgmAndEditingTipsBn.isNotBlank()) {
                    append("🎵 BGM, সাউন্ড ইফেক্ট ও এডিটিং গাইড:\n${remake.bgmAndEditingTipsBn}")
                }
            }.trim()

            CopyableStudioSectionCard(
                title = "🖼️ থাম্বনেইল প্রম্পট ও এডিটিং টিপস",
                accent = StudioRed,
                body = polishBlock,
                onCopy = { clipboard.setText(AnnotatedString(polishBlock)) }
            )
        }

        // 6. Save/Open inside AI Prompt tab too
        OutlinedButton(
            onClick = { onOpenInBlueprintTab(remake) },
            border = BorderStroke(1.dp, ArcCyan),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("yt_remake_open_blueprint_button")
        ) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = ArcCyan,
                modifier = Modifier.size(17.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "এই নতুন রিমেক প্যাকটি AI প্রম্পট ট্যাবে খুলুন →",
                color = ArcCyanBright,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun ScenePromptRowItem(
    index: Int,
    promptText: String,
    onCopy: () -> Unit
) {
    var copied by remember(promptText) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = HudPanelDark,
        border = BorderStroke(0.8.dp, if (copied) HudEmerald else HudBorderCyan),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "SCENE $index",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = JarvisGold,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    )
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = promptText,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = HudTextPrimary,
                        lineHeight = 17.sp,
                        fontSize = 11.5.sp
                    )
                )
            }
            IconButton(
                onClick = {
                    onCopy()
                    copied = true
                },
                modifier = Modifier
                    .size(48.dp)
                    .testTag("yt_remake_copy_scene_$index")
            ) {
                Icon(
                    imageVector = if (copied) Icons.Default.CheckCircle else Icons.Default.ContentCopy,
                    contentDescription = "Copy Scene $index Prompt",
                    tint = if (copied) HudEmerald else ArcCyan,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
