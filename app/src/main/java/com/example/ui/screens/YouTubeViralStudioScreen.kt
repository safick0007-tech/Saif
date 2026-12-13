package com.example.ui.screens

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.core.ytstudio.PeakPublishSlot
import com.example.core.ytstudio.StudioSubTab
import com.example.core.ytstudio.StudioVideoFormat
import com.example.core.ytstudio.VideoViralRemakePack
import com.example.core.ytstudio.ViralBlueprintPayload
import com.example.core.ytstudio.ViralMessageType
import com.example.core.ytstudio.ViralVideoTrendItem
import com.example.data.YouTubeScheduledUploadEntity
import com.example.data.YouTubeViralMessageEntity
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
import com.example.ui.theme.OrbitronFamily
import com.example.viewmodel.SchedulerDraftState
import com.example.viewmodel.YouTubeStudioUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val StudioRed = Color(0xFFFF2B4A)

@Composable
fun YouTubeViralStudioScreen(
    uiState: YouTubeStudioUiState,
    viralMessages: List<YouTubeViralMessageEntity>,
    unreadCount: Int,
    scheduledUploads: List<YouTubeScheduledUploadEntity>,
    isAccessibilityReady: Boolean,
    onSelectSubTab: (StudioSubTab) -> Unit,
    onDismissBanner: () -> Unit,
    onSaveProfile: (channelName: String, niche: String, format: StudioVideoFormat, autoRadar: Boolean, intervalHours: Int) -> Unit,
    onScanLiveViralTrends: () -> Unit,
    onUpdateBlueprintInput: (String, StudioVideoFormat?) -> Unit,
    onGenerateBlueprint: (topic: String?, format: StudioVideoFormat?) -> Unit,
    onOpenBlueprintFromInbox: (YouTubeViralMessageEntity) -> Unit,
    onDeleteInboxMessage: (Long) -> Unit,
    onVideoPickedForCritic: (Uri) -> Unit,
    onUpdateVideoGoalNote: (String) -> Unit,
    onAnalyzePickedVideo: () -> Unit,
    onGenerateViralRemake: () -> Unit,
    onOpenRemakeInBlueprint: (VideoViralRemakePack) -> Unit,
    onTransferBlueprintToScheduler: (ViralBlueprintPayload) -> Unit,
    onTransferVideoReportToScheduler: () -> Unit,
    onVideoPickedForScheduler: (Uri) -> Unit,
    onUpdateSchedulerDraft: ((SchedulerDraftState) -> SchedulerDraftState) -> Unit,
    onSelectPeakSlot: (PeakPublishSlot) -> Unit,
    onSaveScheduledPlan: () -> Unit,
    onSendToYouTubeUpload: (YouTubeScheduledUploadEntity?) -> Unit,
    onDeleteScheduledUpload: (Long) -> Unit,
    onUpdateChannelNiche: (String) -> Unit,
    onGenerateChannelKit: () -> Unit,
    onLaunchGuidedChannelCreation: () -> Unit,
    onStartHandsFreeStudioPilot: (goal: String) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onSpeakText: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 680.dp)
            .padding(horizontal = 14.dp)
            .testTag("youtube_viral_studio_screen")
    ) {
        Spacer(Modifier.height(8.dp))

        // Header + Live Online/Offline Auto-Radar Pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "YOUTUBE VIRAL STUDIO",
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontFamily = OrbitronFamily,
                        color = StudioRed,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
                Text(
                    text = "অটো ভাইরাল ইনবক্স • AI প্রম্পট • ভিডিও রিভিউ • সিডিউল",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = HudTextSecondary,
                        fontSize = 11.sp
                    )
                )
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (uiState.isOnline) HudEmerald.copy(alpha = 0.16f) else JarvisGold.copy(alpha = 0.16f),
                border = BorderStroke(
                    0.9.dp,
                    if (uiState.isOnline) HudEmerald else JarvisGold
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (uiState.isOnline) Icons.Default.CloudDone else Icons.Default.CloudOff,
                        contentDescription = if (uiState.isOnline) "Online" else "Offline",
                        tint = if (uiState.isOnline) HudEmerald else JarvisGold,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (uiState.isOnline) "ONLINE" else "OFFLINE",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = if (uiState.isOnline) HudEmerald else JarvisGold,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp
                        )
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Status / Toast Banner
        AnimatedVisibility(visible = uiState.statusBanner != null) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = ArcCyan.copy(alpha = 0.15f),
                border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.65f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = uiState.statusBanner.orEmpty(),
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = HudTextPrimary,
                            fontSize = 11.5.sp
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onDismissBanner,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss",
                            tint = HudTextSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }

        // 5 Dedicated Studio Sub-Tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StudioSubTab.entries.forEach { tab ->
                val selected = tab == uiState.selectedSubTab
                val badgeText = if (tab == StudioSubTab.INBOX && unreadCount > 0) " ($unreadCount)" else ""
                FilterChip(
                    selected = selected,
                    onClick = { onSelectSubTab(tab) },
                    label = {
                        Text(
                            text = "${tab.labelBn}$badgeText",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp
                            )
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = StudioRed.copy(alpha = 0.25f),
                        selectedLabelColor = Color.White,
                        containerColor = HudPanelDark,
                        labelColor = HudTextSecondary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selected,
                        borderColor = HudBorderCyan,
                        selectedBorderColor = StudioRed
                    ),
                    modifier = Modifier.testTag("yt_studio_tab_${tab.name.lowercase()}")
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        when (uiState.selectedSubTab) {
            StudioSubTab.INBOX -> ViralInboxTabContent(
                uiState = uiState,
                viralMessages = viralMessages,
                onSaveProfile = onSaveProfile,
                onScanLiveViralTrends = onScanLiveViralTrends,
                onGenerateFromTrend = { trend ->
                    onGenerateBlueprint(trend.title, uiState.profile.format)
                },
                onOpenBlueprintFromInbox = onOpenBlueprintFromInbox,
                onDeleteMessage = onDeleteInboxMessage,
                onSpeakText = onSpeakText
            )

            StudioSubTab.AI_PROMPT -> AtoZBlueprintTabContent(
                uiState = uiState,
                onUpdateInput = onUpdateBlueprintInput,
                onGenerate = { onGenerateBlueprint(null, null) },
                onTransferToScheduler = onTransferBlueprintToScheduler,
                onSpeakText = onSpeakText
            )

            StudioSubTab.VIDEO_CRITIC -> VideoCriticTabContent(
                uiState = uiState,
                onVideoPicked = onVideoPickedForCritic,
                onUpdateGoalNote = onUpdateVideoGoalNote,
                onAnalyzeVideo = onAnalyzePickedVideo,
                onGenerateViralRemake = onGenerateViralRemake,
                onOpenRemakeInBlueprint = onOpenRemakeInBlueprint,
                onTransferToScheduler = onTransferVideoReportToScheduler,
                onSpeakText = onSpeakText
            )

            StudioSubTab.SCHEDULER -> SmartSchedulerTabContent(
                uiState = uiState,
                scheduledUploads = scheduledUploads,
                isAccessibilityReady = isAccessibilityReady,
                onVideoPicked = onVideoPickedForScheduler,
                onUpdateDraft = onUpdateSchedulerDraft,
                onSelectPeakSlot = onSelectPeakSlot,
                onSaveSchedule = onSaveScheduledPlan,
                onSendToYouTube = onSendToYouTubeUpload,
                onDeleteUpload = onDeleteScheduledUpload,
                onStartHandsFreePilot = onStartHandsFreeStudioPilot,
                onOpenAccessibilitySettings = onOpenAccessibilitySettings
            )

            StudioSubTab.CHANNEL_KIT -> ChannelCreatorKitTabContent(
                uiState = uiState,
                isAccessibilityReady = isAccessibilityReady,
                onUpdateNiche = onUpdateChannelNiche,
                onGenerateKit = onGenerateChannelKit,
                onLaunchYouTubeChannel = onLaunchGuidedChannelCreation,
                onGenerateFirstVideoPrompt = { idea ->
                    onGenerateBlueprint(idea, uiState.profile.format)
                },
                onStartHandsFreePilot = onStartHandsFreeStudioPilot,
                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                onSpeakText = onSpeakText
            )
        }
    }
}

@Composable
private fun ViralInboxTabContent(
    uiState: YouTubeStudioUiState,
    viralMessages: List<YouTubeViralMessageEntity>,
    onSaveProfile: (String, String, StudioVideoFormat, Boolean, Int) -> Unit,
    onScanLiveViralTrends: () -> Unit,
    onGenerateFromTrend: (ViralVideoTrendItem) -> Unit,
    onOpenBlueprintFromInbox: (YouTubeViralMessageEntity) -> Unit,
    onDeleteMessage: (Long) -> Unit,
    onSpeakText: (String) -> Unit
) {
    var showProfileEditor by remember { mutableStateOf(false) }
    var channelNameDraft by remember(uiState.profile.channelName) { mutableStateOf(uiState.profile.channelName) }
    var nicheDraft by remember(uiState.profile.niche) { mutableStateOf(uiState.profile.niche) }
    var formatDraft by remember(uiState.profile.format) { mutableStateOf(uiState.profile.format) }
    var autoRadarDraft by remember(uiState.profile.autoRadarEnabled) { mutableStateOf(uiState.profile.autoRadarEnabled) }
    var intervalDraft by remember(uiState.profile.scanIntervalHours) { mutableIntStateOf(uiState.profile.scanIntervalHours) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Auto Viral Radar Control Card
        item(key = "viral_radar_control") {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Radar,
                                contentDescription = "Viral Radar",
                                tint = StudioRed,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Column {
                                Text(
                                    text = "অটো ভাইরাল রাডার ও ইনবক্স",
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        color = HudTextPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                                Text(
                                    text = "নিশ: ${uiState.profile.niche} • ${if (uiState.profile.autoRadarEnabled) "প্রতি ${uiState.profile.scanIntervalHours} ঘন্টায় অটো মেসেজ" else "অটো বন্ধ"}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = ArcCyan,
                                        fontSize = 10.5.sp
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(
                            onClick = { showProfileEditor = !showProfileEditor },
                            modifier = Modifier
                                .size(38.dp)
                                .testTag("yt_studio_toggle_profile")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "Configure Channel Niche",
                                tint = JarvisGold
                            )
                        }
                    }

                    if (uiState.profile.pendingOfflineSync && !uiState.isOnline) {
                        Text(
                            text = "⏳ অফলাইন মোড: আগে সেভ করা সব ভাইরাল মেসেজ নিচে পড়তে পারবেন। নেট চালু হলেই Jarvis অটো নতুন ট্রেন্ড পাঠাবে।",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = JarvisGold,
                                fontSize = 11.sp
                            )
                        )
                    }

                    AnimatedVisibility(visible = showProfileEditor) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(HudDeepSpace.copy(alpha = 0.7f))
                                .padding(10.dp)
                        ) {
                            OutlinedTextField(
                                value = channelNameDraft,
                                onValueChange = { channelNameDraft = it },
                                label = { Text("আপনার চ্যানেলের নাম (ঐচ্ছিক)", fontSize = 11.sp) },
                                singleLine = true,
                                colors = studioTextFieldColors(),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = nicheDraft,
                                onValueChange = { nicheDraft = it },
                                label = { Text("কোন ধরনের ভিডিও বানান (নিশ/টপিক)", fontSize = 11.sp) },
                                singleLine = true,
                                colors = studioTextFieldColors(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("yt_studio_niche_input")
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                StudioVideoFormat.entries.forEach { fmt ->
                                    FilterChip(
                                        selected = formatDraft == fmt,
                                        onClick = { formatDraft = fmt },
                                        label = { Text(fmt.labelBn, fontSize = 10.sp) }
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "অটো ভাইরাল মেসেজ ও নোটিফিকেশন",
                                    style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary)
                                )
                                Switch(
                                    checked = autoRadarDraft,
                                    onCheckedChange = { autoRadarDraft = it },
                                    colors = SwitchDefaults.colors(checkedThumbColor = HudEmerald)
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("চেক গ্যাপ:", color = HudTextSecondary, fontSize = 11.sp)
                                listOf(2, 4, 8, 12).forEach { hrs ->
                                    FilterChip(
                                        selected = intervalDraft == hrs,
                                        onClick = { intervalDraft = hrs },
                                        label = { Text("${hrs}ঘ", fontSize = 10.sp) }
                                    )
                                }
                            }
                            Button(
                                onClick = {
                                    onSaveProfile(
                                        channelNameDraft,
                                        nicheDraft,
                                        formatDraft,
                                        autoRadarDraft,
                                        intervalDraft
                                    )
                                    showProfileEditor = false
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ArcCyan,
                                    contentColor = HudDeepSpace
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("yt_studio_save_profile")
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("প্রোফাইল ও অটো-রাডার সেভ করুন", fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Button(
                        onClick = onScanLiveViralTrends,
                        enabled = !uiState.isScanningTrends,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StudioRed,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("yt_studio_scan_now_button")
                    ) {
                        if (uiState.isScanningTrends) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("ইউটিউব ভাইরাল ট্রেন্ড স্ক্যান হচ্ছে...", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Default.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("এখনই ইউটিউব ভাইরাল ভিডিও স্ক্যান করুন", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // 2. Live Trending Videos Found on YouTube right now
        if (uiState.trendingVideos.isNotEmpty()) {
            item(key = "live_trends_strip") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "🔥 এই মুহূর্তে ইউটিউবে ভাইরাল হচ্ছে (${uiState.trendingVideos.size})",
                        style = MaterialTheme.typography.labelLarge.copy(
                            color = JarvisGold,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        uiState.trendingVideos.take(8).forEach { trend ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = HudPanelDark,
                                border = BorderStroke(0.9.dp, HudBorderCyan),
                                modifier = Modifier
                                    .width(210.dp)
                                    .testTag("yt_trend_card_${trend.videoId}")
                                    .clickable { onGenerateFromTrend(trend) }
                            ) {
                                Column {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(106.dp)
                                            .background(Color.Black)
                                    ) {
                                        AsyncImage(
                                            model = trend.thumbnailUrl,
                                            contentDescription = trend.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(5.dp),
                                            color = Color(0xCC000000),
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(4.dp)
                                        ) {
                                            Text(
                                                text = trend.viewsText,
                                                color = HudEmerald,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        Text(
                                            text = trend.title,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = HudTextPrimary,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 11.sp
                                            ),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = "✨ ট্যাপ করে AI প্রম্পট বানান →",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = ArcCyanBright,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 10.sp
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Jarvis Persistent Auto-Message Inbox (Works 100% Offline too!)
        item(key = "inbox_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.NotificationsActive,
                        contentDescription = null,
                        tint = ArcCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "JARVIS অটো-মেসেজ ইনবক্স (${viralMessages.size})",
                        style = MaterialTheme.typography.labelLarge.copy(
                            color = ArcCyanBright,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
                Text(
                    text = "অফলাইনেও সেভ থাকে",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = HudTextMuted,
                        fontSize = 10.sp
                    )
                )
            }
        }

        items(items = viralMessages, key = { it.id }) { msg ->
            ViralInboxMessageCard(
                message = msg,
                onOpenBlueprint = { onOpenBlueprintFromInbox(msg) },
                onSpeak = { onSpeakText("${msg.headline}। ${msg.summaryBn}") },
                onDelete = { onDeleteMessage(msg.id) }
            )
        }
    }
}

@Composable
private fun ViralInboxMessageCard(
    message: YouTubeViralMessageEntity,
    onOpenBlueprint: () -> Unit,
    onSpeak: () -> Unit,
    onDelete: () -> Unit
) {
    val msgType = runCatching { ViralMessageType.valueOf(message.messageType) }
        .getOrDefault(ViralMessageType.VIRAL_ALERT)
    val timeLabel = remember(message.createdAt) {
        SimpleDateFormat("d MMM, h:mm a", Locale.US).format(Date(message.createdAt))
    }

    HudGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("yt_inbox_msg_${message.id}")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!message.isRead) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(StudioRed)
                        )
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        text = msgType.badgeBn,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = if (message.isFromAutoRadar) JarvisGold else ArcCyan,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.5.sp
                        )
                    )
                }
                Text(
                    text = timeLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = HudTextMuted,
                        fontSize = 10.sp
                    )
                )
            }

            Text(
                text = message.headline,
                style = MaterialTheme.typography.titleSmall.copy(
                    color = HudTextPrimary,
                    fontWeight = FontWeight.Bold
                )
            )
            Text(
                text = message.summaryBn,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = HudTextSecondary,
                    lineHeight = 18.sp
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (message.payloadJson.isNotBlank() &&
                    (msgType == ViralMessageType.VIRAL_ALERT || msgType == ViralMessageType.BLUEPRINT)
                ) {
                    Button(
                        onClick = onOpenBlueprint,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ArcCyan,
                            contentColor = HudDeepSpace
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("AI প্রম্পট ও SEO খুলুন", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                OutlinedButton(
                    onClick = onSpeak,
                    border = BorderStroke(0.9.dp, ArcCyan.copy(alpha = 0.6f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Speak", tint = ArcCyan, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("শুনুন", color = ArcCyan, fontSize = 11.sp)
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete message",
                        tint = HudCrimsonAlert.copy(alpha = 0.8f),
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AtoZBlueprintTabContent(
    uiState: YouTubeStudioUiState,
    onUpdateInput: (String, StudioVideoFormat?) -> Unit,
    onGenerate: () -> Unit,
    onTransferToScheduler: (ViralBlueprintPayload) -> Unit,
    onSpeakText: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val bp = uiState.activeBlueprint

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "blueprint_input_card") {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "🎬 A-to-Z AI ভিডিও প্রম্পট, স্ক্রিপ্ট ও SEO মেকার",
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = HudTextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    )
                    OutlinedTextField(
                        value = uiState.blueprintTopicInput,
                        onValueChange = { onUpdateInput(it, null) },
                        label = { Text("কোন টপিকে ভাইরাল ভিডিও বানাবেন?", fontSize = 11.5.sp) },
                        placeholder = { Text("যেমন: ভবিষ্যতের রোবট নিয়ে বাংলা AI গল্প", fontSize = 11.5.sp) },
                        colors = studioTextFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("yt_blueprint_topic_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StudioVideoFormat.entries.forEach { fmt ->
                            FilterChip(
                                selected = uiState.blueprintFormat == fmt,
                                onClick = { onUpdateInput(uiState.blueprintTopicInput, fmt) },
                                label = { Text(fmt.labelBn, fontSize = 10.5.sp) }
                            )
                        }
                    }
                    Button(
                        onClick = onGenerate,
                        enabled = !uiState.isGeneratingBlueprint,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StudioRed,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("yt_blueprint_generate_button")
                    ) {
                        if (uiState.isGeneratingBlueprint) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("A-to-Z ভাইরাল প্যাকেজ তৈরি হচ্ছে...", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("সম্পূর্ণ A-to-Z প্রম্পট ও SEO তৈরি করুন", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        if (bp != null) {
            item(key = "bp_hook_script") {
                CopyableStudioSectionCard(
                    title = "⚡ প্রথম ৩ সেকেন্ডের ভাইরাল হুক ও বাংলা স্ক্রিপ্ট",
                    accent = JarvisGold,
                    body = "হুক (০–৩ সেকেন্ড):\n${bp.hook3SecBn}\n\nসম্পূর্ণ ভয়েসওভার স্ক্রিপ্ট:\n${bp.fullScriptBn}",
                    onCopy = {
                        clipboard.setText(AnnotatedString("${bp.hook3SecBn}\n\n${bp.fullScriptBn}"))
                    },
                    onSpeak = { onSpeakText("${bp.hook3SecBn}। ${bp.fullScriptBn}") }
                )
            }

            item(key = "bp_ai_prompts") {
                val promptBlock = bp.aiVideoPrompts.mapIndexed { idx, p ->
                    "Scene ${idx + 1}: $p"
                }.joinToString("\n\n")
                CopyableStudioSectionCard(
                    title = "🎥 AI ভিডিও জেনারেটর প্রম্পট (Veo / Kling / Runway / Sora)",
                    accent = ArcCyan,
                    body = promptBlock,
                    onCopy = { clipboard.setText(AnnotatedString(promptBlock)) }
                )
            }

            item(key = "bp_thumb_prompt") {
                CopyableStudioSectionCard(
                    title = "🖼️ হাই-CTR থাম্বনেইল AI প্রম্পট",
                    accent = StudioRed,
                    body = bp.thumbnailPrompt,
                    onCopy = { clipboard.setText(AnnotatedString(bp.thumbnailPrompt)) }
                )
            }

            item(key = "bp_seo_pack") {
                val seoFull = buildString {
                    append("🔥 ভাইরাল টাইটেল অপশন:\n")
                    bp.titles.forEachIndexed { idx, t -> append("${idx + 1}. $t\n") }
                    append("\n📝 SEO ডিসক্রিপশন:\n${bp.seoDescription}\n\n")
                    append("🏷️ র‍্যাংকিং ট্যাগ:\n${bp.tags.joinToString(", ")}\n\n")
                    append("#️⃣ হ্যাশট্যাগ:\n${bp.hashtags.joinToString(" ")}\n\n")
                    append("⏰ সেরা সিডিউল সময়: ${bp.bestTimeLabelBn}")
                }
                CopyableStudioSectionCard(
                    title = "📈 হাই-CTR টাইটেল, SEO ডিসক্রিপশন ও ট্যাগ",
                    accent = HudEmerald,
                    body = seoFull,
                    onCopy = { clipboard.setText(AnnotatedString(seoFull)) }
                )
            }

            item(key = "bp_send_scheduler") {
                Button(
                    onClick = { onTransferToScheduler(bp) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HudEmerald,
                        contentColor = HudDeepSpace
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("yt_blueprint_to_scheduler")
                ) {
                    Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("এই SEO নিয়ে সেরা পিক-টাইমে সিডিউল করুন →", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
internal fun CopyableStudioSectionCard(
    title: String,
    accent: Color,
    body: String,
    onCopy: () -> Unit,
    onSpeak: (() -> Unit)? = null
) {
    var copied by remember(body) { mutableStateOf(false) }
    HudGlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        color = accent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp
                    ),
                    modifier = Modifier.weight(1f)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (onSpeak != null) {
                        IconButton(
                            onClick = onSpeak,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = "Read aloud",
                                tint = ArcCyan,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            onCopy()
                            copied = true
                        },
                        border = BorderStroke(0.8.dp, accent.copy(alpha = 0.7f)),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Default.CheckCircle else Icons.Default.ContentCopy,
                            contentDescription = "Copy",
                            tint = accent,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (copied) "কপি হয়েছে" else "কপি",
                            color = accent,
                            fontSize = 10.5.sp
                        )
                    }
                }
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = HudTextPrimary,
                    lineHeight = 19.sp
                )
            )
        }
    }
}

@Composable
internal fun studioTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ArcCyan,
    unfocusedBorderColor = HudBorderCyan,
    focusedTextColor = HudTextPrimary,
    unfocusedTextColor = HudTextPrimary,
    focusedLabelColor = ArcCyan,
    unfocusedLabelColor = HudTextSecondary,
    cursorColor = ArcCyan
)
