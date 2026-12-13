package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.ytstudio.PeakPublishSlot
import com.example.core.ytstudio.StudioVideoFormat
import com.example.core.ytstudio.VideoViralRemakePack
import com.example.data.YouTubeScheduledUploadEntity
import com.example.ui.components.HudGlassCard
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudCrimsonAlert
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudPanelDark
import com.example.ui.theme.HudTextMuted
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGold
import com.example.viewmodel.SchedulerDraftState
import com.example.viewmodel.YouTubeStudioUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tab 3: AI Video Critic — zero-permission Android Photo/Video Picker -> extracts keyframes
 * -> Gemini Vision reviews mistakes with timestamps, strengths, improvement steps & matching SEO!
 */
@Composable
internal fun VideoCriticTabContent(
    uiState: YouTubeStudioUiState,
    onVideoPicked: (Uri) -> Unit,
    onUpdateGoalNote: (String) -> Unit,
    onAnalyzeVideo: () -> Unit,
    onGenerateViralRemake: () -> Unit,
    onOpenRemakeInBlueprint: (VideoViralRemakePack) -> Unit,
    onTransferToScheduler: () -> Unit,
    onSpeakText: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onVideoPicked(uri)
    }
    val report = uiState.activeVideoReport

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "critic_picker_card") {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "🎥 AI ভিডিও রিভিউ ও ভাইরাল প্রম্পট মেকার",
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = HudTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Text(
                        text = "যেকোনো ভিডিও গ্যালারি থেকে সিলেক্ট করুন—Jarvis ১০০%-এর মধ্যে স্কোর ও ভুল-সংশোধন দেখাবে এবং আরও বেশি ভিউ পেতে নতুন সাজানো স্ক্রিপ্ট ও AI ভিডিও প্রম্পট তৈরি করে দেবে।",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = HudTextSecondary,
                            fontSize = 11.5.sp
                        )
                    )

                    OutlinedButton(
                        onClick = {
                            videoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        },
                        border = BorderStroke(1.dp, ArcCyan),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("yt_critic_pick_video_button")
                    ) {
                        Icon(Icons.Default.VideoLibrary, contentDescription = null, tint = ArcCyan)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (uiState.pickedVideoName.isBlank()) {
                                "গ্যালারি থেকে আপনার ভিডিও সিলেক্ট করুন"
                            } else {
                                "সিলেক্টেড: ${uiState.pickedVideoName}"
                            },
                            color = ArcCyanBright,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedTextField(
                        value = uiState.videoGoalNote,
                        onValueChange = onUpdateGoalNote,
                        label = { Text("ভিডিওর বিষয় বা লক্ষ্য (ঐচ্ছিক)", fontSize = 11.sp) },
                        placeholder = { Text("যেমন: এটা আমার নতুন AI Shorts ভিডিও", fontSize = 11.sp) },
                        singleLine = true,
                        colors = studioTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = onAnalyzeVideo,
                        enabled = !uiState.isReviewingVideo && uiState.pickedVideoUri.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StudioRed,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("yt_critic_analyze_button")
                    ) {
                        if (uiState.isReviewingVideo) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Jarvis ভিডিওর ফ্রেম চেক করছে...", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("ভিডিও চেক করে ভুল-ঠিক ও গাইডলাইন দিন", fontWeight = FontWeight.Bold)
                        }
                    }

                    if (uiState.pickedVideoUri.isNotBlank() && report == null) {
                        OutlinedButton(
                            onClick = onGenerateViralRemake,
                            enabled = !uiState.isReviewingVideo && !uiState.isGeneratingVideoRemake,
                            border = BorderStroke(1.dp, JarvisGold),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("yt_critic_direct_remake_button")
                        ) {
                            if (uiState.isGeneratingVideoRemake) {
                                CircularProgressIndicator(
                                    color = JarvisGold,
                                    strokeWidth = 2.2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "ভিডিও যাচাই ও নতুন প্রম্পট সাজানো হচ্ছে...",
                                    color = JarvisGold,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.RocketLaunch,
                                    contentDescription = null,
                                    tint = JarvisGold,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "সরাসরি ভিডিও যাচাই + নতুন ভাইরাল প্রম্পট বানান",
                                    color = JarvisGold,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        if (report != null) {
            item(key = "critic_score_card") {
                HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "ভাইরাল স্কোর: ${report.overallScore}/100",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        color = if (report.overallScore >= 75) HudEmerald else JarvisGold,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                                Text(
                                    text = report.viralPotentialLabelBn,
                                    style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
                                )
                            }
                            OutlinedButton(
                                onClick = { onSpeakText(report.voiceSummaryBn) },
                                border = BorderStroke(1.dp, ArcCyan)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Listen", tint = ArcCyan, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("ভয়েসে শুনুন", color = ArcCyan, fontSize = 11.sp)
                            }
                        }

                        ScoreBarRow("প্রথম ৩ সেকেন্ডের হুক", report.hookScore, StudioRed)
                        ScoreBarRow("ভিজ্যুয়াল ও লাইটিং", report.visualScore, ArcCyan)
                        ScoreBarRow("এডিটিং পেসিং ও রিটেনশন", report.pacingScore, HudEmerald)

                        if (report.sampledFrames.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "স্ক্যান করা ভিডিও ফ্রেম (${report.sampledFrames.size}):",
                                style = MaterialTheme.typography.labelSmall.copy(color = HudTextMuted)
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                report.sampledFrames.forEachIndexed { idx, bmp ->
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Video keyframe ${idx + 1}",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(width = 96.dp, height = 64.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color.Black)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(key = "critic_viral_remake_cta") {
                ViralRemakeCtaCard(
                    report = report,
                    isGenerating = uiState.isGeneratingVideoRemake,
                    hasRemakeReady = uiState.activeVideoRemake != null,
                    onGenerateRemake = onGenerateViralRemake
                )
            }

            val remakePack = uiState.activeVideoRemake
            if (remakePack != null) {
                item(key = "critic_viral_remake_result") {
                    VideoViralRemakeResultSection(
                        remake = remakePack,
                        onOpenInBlueprintTab = onOpenRemakeInBlueprint,
                        onSpeakText = onSpeakText
                    )
                }
            }

            if (report.mistakesWithTimestamps.isNotEmpty()) {
                item(key = "critic_mistakes") {
                    val txt = report.mistakesWithTimestamps.joinToString("\n• ", prefix = "• ")
                    CopyableStudioSectionCard(
                        title = "⚠️ ভিডিওতে কোথায় ভুল হচ্ছে (সংশোধন করুন)",
                        accent = StudioRed,
                        body = txt,
                        onCopy = { clipboard.setText(AnnotatedString(txt)) },
                        onSpeak = { onSpeakText("ভিডিওর যেসব জায়গা ঠিক করতে হবে: $txt") }
                    )
                }
            }

            if (report.whatIsGood.isNotEmpty()) {
                item(key = "critic_good") {
                    val txt = report.whatIsGood.joinToString("\n• ", prefix = "• ")
                    CopyableStudioSectionCard(
                        title = "✅ ভিডিওতে যা যা ভালো হয়েছে",
                        accent = HudEmerald,
                        body = txt,
                        onCopy = { clipboard.setText(AnnotatedString(txt)) }
                    )
                }
            }

            if (report.improvementSteps.isNotEmpty()) {
                item(key = "critic_fixes") {
                    val txt = report.improvementSteps.mapIndexed { i, s -> "${i + 1}) $s" }.joinToString("\n")
                    CopyableStudioSectionCard(
                        title = "🚀 বেশি ভিউ ও সাবস্ক্রাইবার পেতে করণীয়",
                        accent = JarvisGold,
                        body = txt,
                        onCopy = { clipboard.setText(AnnotatedString(txt)) },
                        onSpeak = { onSpeakText(txt) }
                    )
                }
            }

            item(key = "critic_seo_and_schedule") {
                val seoText = buildString {
                    append("টাইটেল:\n")
                    report.suggestedTitles.forEachIndexed { i, t -> append("${i + 1}. $t\n") }
                    append("\nডিসক্রিপশন:\n${report.seoDescription}\n\n")
                    append("ট্যাগ: ${report.tags.joinToString(", ")}")
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CopyableStudioSectionCard(
                        title = "📈 এই ভিডিওর সেরা ভাইরাল টাইটেল ও SEO",
                        accent = ArcCyan,
                        body = seoText,
                        onCopy = { clipboard.setText(AnnotatedString(seoText)) }
                    )
                    Button(
                        onClick = onTransferToScheduler,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HudEmerald,
                            contentColor = HudDeepSpace
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("yt_critic_to_scheduler")
                    ) {
                        Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("এই ভিডিওটি সেরা পিক-টাইমে সিডিউল করুন →", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreBarRow(label: String, score: Int, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary))
            Text("$score%", style = MaterialTheme.typography.labelSmall.copy(color = color, fontWeight = FontWeight.Bold))
        }
        LinearProgressIndicator(
            progress = { (score / 100f).coerceIn(0f, 1f) },
            color = color,
            trackColor = HudDeepSpace,
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(4.dp))
        )
    }
}

/**
 * Tab 4: Smart Viral Peak-Time Scheduler & Direct Schedule/Unlisted YouTube Publisher + Hands-Free Pilot!
 */
@Composable
internal fun SmartSchedulerTabContent(
    uiState: YouTubeStudioUiState,
    scheduledUploads: List<YouTubeScheduledUploadEntity>,
    isAccessibilityReady: Boolean,
    onVideoPicked: (Uri) -> Unit,
    onUpdateDraft: ((SchedulerDraftState) -> SchedulerDraftState) -> Unit,
    onSelectPeakSlot: (PeakPublishSlot) -> Unit,
    onSaveSchedule: () -> Unit,
    onSendToYouTube: (YouTubeScheduledUploadEntity?) -> Unit,
    onDeleteUpload: (Long) -> Unit,
    onStartHandsFreePilot: (String) -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    val draft = uiState.schedulerDraft
    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onVideoPicked(uri)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "scheduler_form") {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "⏰ স্মার্ট ভাইরাল টাইম সিডিউলার",
                            style = MaterialTheme.typography.titleSmall.copy(
                                color = HudTextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = HudEmerald.copy(alpha = 0.16f),
                            border = BorderStroke(0.8.dp, HudEmerald)
                        ) {
                            Text(
                                text = "Schedule / Unlisted ফার্স্ট",
                                color = HudEmerald,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Text(
                        text = "সাথে সাথে Public না করে আগে Unlisted/Schedule রেখে পিক-টাইমে ছাড়লে HD প্রসেসিং ও অ্যালগরিদম বুস্ট সবচেয়ে ভালো পাওয়া যায়।",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = HudTextSecondary,
                            fontSize = 11.sp
                        )
                    )

                    OutlinedButton(
                        onClick = {
                            videoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        },
                        border = BorderStroke(1.dp, ArcCyan),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("yt_scheduler_pick_video")
                    ) {
                        Icon(Icons.Default.VideoFile, contentDescription = null, tint = ArcCyan)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (draft.videoDisplayName.isBlank()) {
                                "আপলোডের ভিডিও সিলেক্ট করুন"
                            } else {
                                "ভিডিও: ${draft.videoDisplayName}"
                            },
                            color = ArcCyanBright,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(StudioVideoFormat.SHORTS, StudioVideoFormat.LONG).forEach { fmt ->
                            FilterChip(
                                selected = draft.format == fmt,
                                onClick = { onUpdateDraft { it.copy(format = fmt) } },
                                label = { Text(fmt.labelBn, fontSize = 10.5.sp) }
                            )
                        }
                        FilterChip(
                            selected = draft.visibilityMode == "SCHEDULED",
                            onClick = {
                                onUpdateDraft {
                                    it.copy(visibilityMode = if (it.visibilityMode == "SCHEDULED") "UNLISTED" else "SCHEDULED")
                                }
                            },
                            label = {
                                Text(
                                    if (draft.visibilityMode == "SCHEDULED") "মোড: Schedule" else "মোড: Unlisted",
                                    fontSize = 10.5.sp
                                )
                            }
                        )
                    }

                    Text(
                        text = "🔥 Jarvis প্রস্তাবিত সেরা ভাইরাল পিক-টাইম:",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = JarvisGold,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        uiState.peakSlots.forEach { slot ->
                            val selected = slot.id == draft.selectedSlotId
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) ArcCyan.copy(alpha = 0.20f) else HudPanelDark,
                                border = BorderStroke(
                                    width = if (selected) 1.2.dp else 0.7.dp,
                                    color = if (selected) ArcCyan else HudBorderCyan
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("yt_peak_slot_${slot.id}")
                                    .clickable { onSelectPeakSlot(slot) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (slot.isRecommended) "⭐ ${slot.labelBn} (সেরা)" else slot.labelBn,
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                color = if (selected) Color.White else HudTextPrimary,
                                                fontWeight = FontWeight.Bold
                                            )
                                        )
                                        Text(
                                            text = slot.reasonBn,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = if (selected) ArcCyanBright else HudTextMuted,
                                                fontSize = 10.5.sp
                                            )
                                        )
                                    }
                                    if (selected) {
                                        Text("নির্বাচিত", color = HudEmerald, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = draft.title,
                        onValueChange = { v -> onUpdateDraft { it.copy(title = v) } },
                        label = { Text("ভাইরাল ভিডিও টাইটেল", fontSize = 11.sp) },
                        colors = studioTextFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("yt_scheduler_title_input")
                    )
                    OutlinedTextField(
                        value = draft.description,
                        onValueChange = { v -> onUpdateDraft { it.copy(description = v) } },
                        label = { Text("SEO ডিসক্রিপশন ও হ্যাশট্যাগ", fontSize = 11.sp) },
                        minLines = 2,
                        maxLines = 4,
                        colors = studioTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = draft.tagsCsv,
                        onValueChange = { v -> onUpdateDraft { it.copy(tagsCsv = v) } },
                        label = { Text("ট্যাগ (কমা দিয়ে)", fontSize = 11.sp) },
                        singleLine = true,
                        colors = studioTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = onSaveSchedule,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ArcCyan,
                            contentColor = HudDeepSpace
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("yt_scheduler_save_button")
                    ) {
                        Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("পিক-টাইম সিডিউল ও অ্যালার্ট সেভ করুন", fontWeight = FontWeight.Bold)
                    }

                    Button(
                        onClick = { onSendToYouTube(null) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StudioRed,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("yt_scheduler_send_youtube_button")
                    ) {
                        Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("YouTube-এ Schedule/Unlisted আপলোড পাঠান", fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = {
                            if (isAccessibilityReady) {
                                val goal = "YouTube Studio খুলে টাইটেল '${draft.title.take(60)}', ডিসক্রিপশন ও ট্যাগ বসিয়ে Visibility Schedule/Unlisted সেট করতে সাহায্য করো"
                                onStartHandsFreePilot(goal)
                            } else {
                                onOpenAccessibilitySettings()
                            }
                        },
                        border = BorderStroke(1.dp, JarvisGold),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("yt_scheduler_pilot_button")
                    ) {
                        Icon(Icons.Default.SmartToy, contentDescription = null, tint = JarvisGold, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isAccessibilityReady) {
                                "Hands-Free Pilot দিয়ে YouTube Studio অটো-ফিল"
                            } else {
                                "অটো-ফিল চালু করতে Accessibility পারমিশন দিন"
                            },
                            color = JarvisGold,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.5.sp
                        )
                    }
                }
            }
        }

        if (scheduledUploads.isNotEmpty()) {
            item(key = "scheduled_list_header") {
                Text(
                    text = "📅 আপনার সিডিউল করা ভিডিও তালিকা (${scheduledUploads.size})",
                    style = MaterialTheme.typography.labelLarge.copy(
                        color = ArcCyanBright,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
            items(items = scheduledUploads, key = { it.id }) { item ->
                val timeStr = remember(item.scheduledAtMillis) {
                    SimpleDateFormat("d MMM, h:mm a", Locale.US).format(Date(item.scheduledAtMillis))
                }
                HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "⏰ $timeStr • ${item.visibilityMode}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (item.status == "READY") StudioRed else JarvisGold,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                            Text(
                                text = item.status,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (item.status == "PUBLISHED") HudEmerald else ArcCyan,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall.copy(
                                color = HudTextPrimary,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (item.peakTimeReasonBn.isNotBlank()) {
                            Text(
                                text = item.peakTimeReasonBn,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = HudTextSecondary,
                                    fontSize = 11.sp
                                )
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onSendToYouTube(item) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = StudioRed,
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("YouTube-এ পাঠান", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            }
                            IconButton(
                                onClick = { onDeleteUpload(item.id) },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Delete schedule",
                                    tint = HudCrimsonAlert
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Tab 5: Channel Creator & Branding Kit — Names, @Handles, SEO About, Keywords,
 * Logo/Banner AI Prompts, First 3 Video Ideas & Guided YouTube Channel Creation!
 */
@Composable
internal fun ChannelCreatorKitTabContent(
    uiState: YouTubeStudioUiState,
    isAccessibilityReady: Boolean,
    onUpdateNiche: (String) -> Unit,
    onGenerateKit: () -> Unit,
    onLaunchYouTubeChannel: () -> Unit,
    onGenerateFirstVideoPrompt: (String) -> Unit,
    onStartHandsFreePilot: (String) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onSpeakText: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val kit = uiState.activeChannelKit

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "channel_kit_input") {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "🚀 নতুন YouTube চ্যানেল ক্রিয়েটর ও ব্র্যান্ডিং কিট",
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = HudTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Text(
                        text = "আপনার চ্যানেলের টপিক লিখুন—Jarvis ইউনিক নাম, @Handle, SEO About, চ্যানেল কিওয়ার্ড, লোগো-ব্যানার প্রম্পট বানিয়ে YouTube চ্যানেল খুলতে গাইড করবে।",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = HudTextSecondary,
                            fontSize = 11.5.sp
                        )
                    )
                    OutlinedTextField(
                        value = uiState.channelNicheInput,
                        onValueChange = onUpdateNiche,
                        label = { Text("কোন বিষয়ে নতুন চ্যানেল খুলতে চান?", fontSize = 11.5.sp) },
                        placeholder = { Text("যেমন: বাংলা AI রহস্য গল্প ও ফ্যাক্টস", fontSize = 11.5.sp) },
                        colors = studioTextFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("yt_channel_niche_input")
                    )
                    Button(
                        onClick = onGenerateKit,
                        enabled = !uiState.isGeneratingChannelKit,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StudioRed,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("yt_channel_generate_kit_button")
                    ) {
                        if (uiState.isGeneratingChannelKit) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("চ্যানেল ব্র্যান্ডিং কিট তৈরি হচ্ছে...", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Default.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("চ্যানেল নাম, Handle ও SEO কিট বানান", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        if (kit != null) {
            item(key = "kit_names_about") {
                val body = buildString {
                    append("🏷️ প্রস্তাবিত চ্যানেল নাম:\n")
                    kit.channelNames.forEachIndexed { i, n -> append("${i + 1}. $n\n") }
                    append("\n@ Handle:\n${kit.handles.joinToString("  •  ")}\n\n")
                    append("📝 SEO About ডিসক্রিপশন:\n${kit.aboutSeoBn}\n\n")
                    append("🔑 চ্যানেল কিওয়ার্ড:\n${kit.channelKeywords.joinToString(", ")}")
                }
                CopyableStudioSectionCard(
                    title = "✨ চ্যানেলের নাম, @Handle ও SEO About",
                    accent = ArcCyan,
                    body = body,
                    onCopy = { clipboard.setText(AnnotatedString(body)) },
                    onSpeak = { onSpeakText(kit.voiceSummaryBn) }
                )
            }

            item(key = "kit_logo_banner") {
                val body = "🎨 লোগো AI প্রম্পট:\n${kit.logoPrompt}\n\n🖼️ ব্যানার (2560x1440) AI প্রম্পট:\n${kit.bannerPrompt}"
                CopyableStudioSectionCard(
                    title = "🎨 লোগো ও ব্যানার AI প্রম্পট",
                    accent = JarvisGold,
                    body = body,
                    onCopy = { clipboard.setText(AnnotatedString(body)) }
                )
            }

            if (kit.firstThreeVideoIdeas.isNotEmpty()) {
                item(key = "kit_first_videos") {
                    HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "🎬 চ্যানেল শুরুর প্রথম ৩টি ভাইরাল ভিডিও আইডিয়া",
                                style = MaterialTheme.typography.titleSmall.copy(
                                    color = HudEmerald,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                            kit.firstThreeVideoIdeas.forEachIndexed { idx, idea ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = HudPanelDark,
                                    border = BorderStroke(0.7.dp, HudBorderCyan),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onGenerateFirstVideoPrompt(idea) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${idx + 1}. $idea",
                                            style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary),
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("প্রম্পট →", color = ArcCyanBright, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item(key = "kit_guided_create") {
                HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "📱 গাইডেড চ্যানেল তৈরি (YouTube-এ যান)",
                            style = MaterialTheme.typography.titleSmall.copy(
                                color = StudioRed,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        kit.creationStepsBn.forEach { step ->
                            Text(
                                text = step,
                                style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
                            )
                        }
                        Button(
                            onClick = onLaunchYouTubeChannel,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = StudioRed,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("yt_channel_open_youtube_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("নাম কপি করে YouTube চ্যানেল পেজ খুলুন", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = {
                                if (isAccessibilityReady) {
                                    val chName = kit.channelNames.firstOrNull().orEmpty()
                                    val handle = kit.handles.firstOrNull().orEmpty()
                                    onStartHandsFreePilot(
                                        "YouTube খুলে Create Channel পেজে গিয়ে চ্যানেলের নাম '$chName' ও হ্যান্ডেল '$handle' বসাতে গাইড করো"
                                    )
                                } else {
                                    onOpenAccessibilitySettings()
                                }
                            },
                            border = BorderStroke(1.dp, JarvisGold),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Icon(Icons.Default.SmartToy, contentDescription = null, tint = JarvisGold, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (isAccessibilityReady) {
                                    "Hands-Free Pilot দিয়ে চ্যানেল ফর্ম বসাতে সাহায্য নিন"
                                } else {
                                    "হ্যান্ডস-ফ্রি গাইডের জন্য Accessibility চালু করুন"
                                },
                                color = JarvisGold,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
