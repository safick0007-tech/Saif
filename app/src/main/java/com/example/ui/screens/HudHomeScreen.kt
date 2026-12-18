package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScheduleSend
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.StopScreenShare
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.core.SystemMonitor
import com.example.core.accessibility.AccessibilitySafetyShield
import com.example.core.accessibility.AccessibilityShieldUiState
import com.example.core.ai.TranslatorLanguagePair
import com.example.core.notifications.NotificationReaderUiState
import com.example.core.voice.VoiceState
import com.example.data.AssistantSettings
import com.example.data.ChatMessageEntity
import com.example.data.CitationSerializer
import com.example.data.MessageRole
import com.example.data.ReminderEntity
import com.example.data.RoutineEntity
import com.example.data.ScheduledPhotoJobEntity
import com.example.data.ScheduledPhotoStatus
import com.example.ui.components.AppListReaderCard
import com.example.ui.components.ArcReactorCanvas
import com.example.ui.components.BatteryBoltMiniGauge
import com.example.ui.components.CitationChipRow
import com.example.ui.components.EmpatheticCheckInBanner
import com.example.ui.components.EnergyOrbMiniGauge
import com.example.ui.components.HolographicArchCaptionsOverlay
import com.example.ui.components.HolographicAvatarCanvas
import com.example.ui.components.HolographicGirlfriendAvatar
import com.example.ui.components.HolographicMiniPlayerBar
import com.example.ui.components.HolographicPhotoScannerPanel
import com.example.ui.components.HudGlassCard
import com.example.ui.components.HudLeftMoodSensorMiniDisplay
import com.example.ui.components.HudTelemetryHeader
import com.example.ui.components.HudVolumeFeedbackBar
import com.example.core.holocanvas.HoloStyle
import com.example.ui.components.IncomingCallVoiceBanner
import com.example.ui.components.InlineHoloCanvasStage
import com.example.ui.components.IronManListeningLightOverlay
import com.example.ui.components.LiveScreenAssistantCard
import com.example.ui.components.LiveSoulActiveBanner
import com.example.ui.components.MoodTelemetryBadge
import com.example.ui.components.MorningBriefingHudCard
import com.example.ui.components.SmartNotificationReplyBanner
import com.example.ui.components.SuitDiagnosticsHudCard
import com.example.ui.components.VoiceMicGoldButton
import com.example.ui.components.VoiceTranslatorHudPanel
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudBorderGold
import com.example.ui.theme.HudCrimsonAlert
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudGlassElevated
import com.example.ui.theme.HudPanelDark
import com.example.ui.theme.HudTextMuted
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright
import com.example.ui.theme.LocalJarvisPalette
import com.example.ui.theme.OrbitronFamily
import com.example.viewmodel.AgentSubTab
import com.example.viewmodel.CommunicationPermissionsState
import com.example.viewmodel.HudLiveState
import com.example.viewmodel.JarvisTab
import com.example.viewmodel.ReactorState

@Composable
fun HudHomeScreen(
    hudState: HudLiveState,
    accessibilityState: AccessibilityShieldUiState,
    notificationReaderState: NotificationReaderUiState,
    commsState: CommunicationPermissionsState,
    settings: AssistantSettings,
    messages: List<ChatMessageEntity>,
    reminders: List<ReminderEntity>,
    routines: List<RoutineEntity>,
    scheduledPhotoJobs: List<ScheduledPhotoJobEntity>,
    onSendCommand: (String) -> Unit,
    onToggleLiveSoulCenter: () -> Unit,
    onPauseLiveSoulForTyping: () -> Unit,
    onStartOneShotDictation: () -> Unit,
    onToggleMoodSensor: (Boolean) -> Unit,
    onScanMoodNow: () -> Unit = {},
    onAttachMoodPreview: (androidx.lifecycle.LifecycleOwner, androidx.camera.core.Preview.SurfaceProvider) -> Unit = { _, _ -> },
    onDetachMoodPreview: () -> Unit = {},
    onToggleGirlfriendMode: (Boolean) -> Unit = {},
    onOpenIslamicHub: (com.example.core.islamic.IslamicHubTab) -> Unit = {},
    onOpenNewsSportsHub: (com.example.core.news.NewsSportsHubTab) -> Unit = {},
    onStartLiveSoul: () -> Unit,
    onStopLiveSoul: () -> Unit,
    onToggleLiveSoulPiano: (Boolean) -> Unit,
    onEmpathyStartLiveSoul: () -> Unit,
    onEmpathyPlayMusic: () -> Unit,
    onEmpathyImFine: () -> Unit,
    onExternalCameraBusy: (Boolean) -> Unit,
    onAnswerIncomingCall: () -> Unit,
    onStopSpeaking: () -> Unit,
    onSpeakText: (String) -> Unit,
    onToggleAvatarMode: () -> Unit,
    onRefreshBriefing: () -> Unit,
    onToggleFlashlight: (Boolean) -> Unit,
    onRunRoutine: (RoutineEntity) -> Unit,
    onOpenUrl: (String) -> Unit,
    onLaunchApp: (String) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onDismissAppListCard: () -> Unit,
    onHologramPickUri: (Uri) -> Unit,
    onHologramCaptureBitmap: (Bitmap) -> Unit,
    onAskHologramFollowUp: (String) -> Unit,
    onCloseHologramScanner: () -> Unit,
    onToggleMiniPlayer: () -> Unit,
    onNextMiniPlayer: () -> Unit,
    onPrevMiniPlayer: () -> Unit,
    onSeekMiniPlayer: (Long) -> Unit,
    onCloseMiniPlayer: () -> Unit,
    onDismissVolumeFeedback: () -> Unit,
    onOpenPhotoScheduler: () -> Unit,
    onToggleTranslatorMode: (Boolean) -> Unit,
    onSelectTranslatorPair: (TranslatorLanguagePair) -> Unit,
    onTranslateTypedText: (String) -> Unit,
    onRunSuitDiagnostics: () -> Unit,
    onDismissSuitDiagnostics: () -> Unit,
    onDismissMorningBriefing: () -> Unit,
    onDismissScreenAssist: () -> Unit,
    onUpdateNotificationReplyDraft: (String) -> Unit,
    onVoiceReplyNotification: () -> Unit,
    onConfirmSendNotificationReply: () -> Unit,
    onDismissNotificationBanner: () -> Unit,
    onToggleHoloCanvas: () -> Unit = {},
    aiMasterState: com.example.core.screencast.AiMasterUiState = com.example.core.screencast.AiMasterUiState(),
    onToggleLiveWithJarvis: () -> Unit = {},
    onToggleLiveMute: () -> Unit = {},
    onToggleLiveScreenShare: () -> Unit = {},
    onSelectHoloStyle: (HoloStyle) -> Unit = {},
    onToggleHoloArCamera: (Boolean) -> Unit = {},
    onSwitchHoloCameraFacing: () -> Unit = {},
    onDetectHoloCameraNow: () -> Unit = {},
    onToggleHoloDetailsExpanded: () -> Unit = {},
    onHoloCameraFrameCaptured: (Bitmap) -> Unit = {},
    onSaveHoloToGallery: (Int) -> Unit = {},
    onShareHoloProjection: (Int) -> Unit = {},
    onClearHoloMedia: () -> Unit = {},
    onCloseHoloCanvas: () -> Unit = {},
    onDismissStardustHologram: () -> Unit = {},
    onSubmitHoloPrompt: (String) -> Unit = {},
    onHoloSilentVoiceClick: () -> Unit = {},
    ytStudioUnreadCount: Int = 0,
    onNavigateTab: (JarvisTab) -> Unit,
    onOpenVisionTab: () -> Unit,
    onDismissBanner: () -> Unit
) {
    val palette = LocalJarvisPalette.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var commandText by rememberSaveable { mutableStateOf("") }

    // Zero-permission Android Photo Picker for Holographic Photo Scanner
    val holoGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onHologramPickUri(uri)
    }

    // Camera capture preview for Holographic Photo Scanner
    val holoCameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bitmap ->
        onExternalCameraBusy(false)
        if (bitmap != null) onHologramCaptureBitmap(bitmap)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onExternalCameraBusy(true)
            holoCameraLauncher.launch(null)
        }
    }

    val moodCameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onToggleMoodSensor(true)
        }
    }

    fun handleMoodSensorToggle(targetEnabled: Boolean) {
        if (!targetEnabled) {
            onToggleMoodSensor(false)
            return
        }
        val hasCameraPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (hasCameraPerm) {
            onToggleMoodSensor(true)
        } else {
            moodCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun launchHoloGallery() {
        holoGalleryLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    fun launchHoloCamera() {
        val hasCameraPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (hasCameraPerm) {
            onExternalCameraBusy(true)
            holoCameraLauncher.launch(null)
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val oneShotMicPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onStartOneShotDictation()
    }

    fun requestOneShotMic() {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            onStartOneShotDictation()
        } else {
            oneShotMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    var pendingLiveSoulWithMood by remember { mutableStateOf(false) }

    val liveSoulMicPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            if (pendingLiveSoulWithMood) {
                pendingLiveSoulWithMood = false
                onEmpathyStartLiveSoul()
            } else {
                onToggleLiveSoulCenter()
            }
        } else {
            pendingLiveSoulWithMood = false
        }
    }

    fun launchLiveSoulSafely(fromEmpathyBanner: Boolean) {
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (fromEmpathyBanner) {
            if (hasMic) {
                onEmpathyStartLiveSoul()
            } else {
                pendingLiveSoulWithMood = true
                liveSoulMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
            return
        }
        if (hudState.liveSoul.isActive || hasMic) {
            onToggleLiveSoulCenter()
        } else {
            pendingLiveSoulWithMood = false
            liveSoulMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val pendingReminderCount = remember(reminders) { reminders.count { !it.isCompleted } }
    val isBangla = settings.languageMode == "BN" || settings.languageMode == "AUTO"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 680.dp)
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        val isHoloYouTubeMode = hudState.holoCanvas.isOpen &&
            hudState.holoCanvas.mode == com.example.core.holocanvas.HoloCanvasMode.YOUTUBE_PLAYER
        var isYouTubeWebViewTouching by remember(isHoloYouTubeMode) { mutableStateOf(false) }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            userScrollEnabled = !isYouTubeWebViewTouching,
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 1. Live HUD Telemetry Header & Digital Clock
            item(key = "telemetry_header") {
                HudTelemetryHeader(
                    telemetry = hudState.telemetry,
                    reactorState = hudState.reactorState,
                    activeTaskLabel = hudState.activeTaskLabel
                )
            }

            // 1b. Subtle Safety Shield HUD Status Pill
            if (accessibilityState.safetyShieldActive || accessibilityState.isOperational) {
                item(key = "safety_shield_pill") {
                    val shieldPaused = accessibilityState.safetyShieldActive
                    val pillText = if (shieldPaused) {
                        accessibilityState.safetyShieldReason.ifBlank {
                            AccessibilitySafetyShield.FINANCIAL_SHIELD_STATUS
                        }
                    } else {
                        "Hands-Free Shield Armed • Financial Apps Excluded"
                    }
                    val accent = if (shieldPaused) JarvisGoldBright else HudEmerald
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = accent.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .testTag("hud_safety_shield_badge")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = pillText,
                                tint = accent,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = pillText,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = accent,
                                    fontWeight = FontWeight.SemiBold
                                )
                            )
                        }
                    }
                }
            }

            // 1b-mood. Subtle Stealth Mood & Empathy Telemetry Pill (Tap to scan immediately)
            val isGirlfriendActive = settings.assistantPersonality == "GIRLFRIEND"
            if (settings.moodSensorEnabled) {
                item(key = "mood_telemetry_badge") {
                    MoodTelemetryBadge(
                        state = hudState.moodSensor,
                        isGirlfriendMode = isGirlfriendActive,
                        onTapScanNow = onScanMoodNow
                    )
                }
            } else if (isGirlfriendActive) {
                item(key = "girlfriend_active_pill") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = JarvisGold.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, JarvisGoldBright.copy(alpha = 0.72f)),
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .testTag("hud_girlfriend_mode_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Favorite,
                                contentDescription = "Girlfriend Mode Active",
                                tint = JarvisGoldBright,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "GIRLFRIEND MODE ACTIVE ❤️",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = OrbitronFamily,
                                    color = JarvisGoldBright,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp
                                )
                            )
                        }
                    }
                }
            }

            if (isGirlfriendActive) {
                item(key = "girlfriend_islamic_deen_quick_bar") {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(com.example.core.news.NewsSportsHubTab.entries) { newsTab ->
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = Color(0xFF280C1B),
                                border = BorderStroke(1.dp, Color(0xFFFF5C8A).copy(alpha = 0.78f)),
                                modifier = Modifier
                                    .clickable { onOpenNewsSportsHub(newsTab) }
                                    .testTag("hud_news_${newsTab.name.lowercase()}_chip")
                            ) {
                                Text(
                                    text = newsTab.titleBn,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = Color(0xFFFFE082),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp
                                    ),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                        items(com.example.core.islamic.IslamicHubTab.entries) { islamicTab ->
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = Color(0xFF0A261F),
                                border = BorderStroke(1.dp, Color(0xFF34D399).copy(alpha = 0.72f)),
                                modifier = Modifier
                                    .clickable { onOpenIslamicHub(islamicTab) }
                                    .testTag("hud_islamic_${islamicTab.name.lowercase()}_chip")
                            ) {
                                Text(
                                    text = islamicTab.titleBn,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = Color(0xFFF5C451),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp
                                    ),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 1b-empathy. Empathetic Check-In Card when Sad / Upset / Tired is detected
            hudState.moodSensor.activeCheckIn?.let { checkIn ->
                item(key = "empathetic_checkin_${checkIn.timestamp}") {
                    EmpatheticCheckInBanner(
                        card = checkIn,
                        isGirlfriendMode = isGirlfriendActive,
                        onStartLiveSoulWithMood = { launchLiveSoulSafely(fromEmpathyBanner = true) },
                        onPlaySoothingMusic = onEmpathyPlayMusic,
                        onImFine = onEmpathyImFine
                    )
                }
            }

            // 1b-livesoul. Live Soul Mode Active Emotional Audio HUD Indicator & Controls
            if (hudState.liveSoul.isActive) {
                item(key = "live_soul_active_banner") {
                    LiveSoulActiveBanner(
                        state = hudState.liveSoul,
                        onToggleAmbientPiano = onToggleLiveSoulPiano,
                        onEndSession = onStopLiveSoul
                    )
                }
            }

            // 1b-call. Live Incoming Call Voice Answer Banner when phone is ringing
            if (commsState.isIncomingCallRinging) {
                item(key = "incoming_call_voice_banner") {
                    IncomingCallVoiceBanner(
                        autoSpeakerphone = settings.autoSpeakerphoneOnVoiceAnswer,
                        onAnswerNow = onAnswerIncomingCall
                    )
                }
            }

            // 1b-notif. Hands-Free Smart Notification Reader & Direct Inline Reply Banner
            if (notificationReaderState.activeIncoming != null) {
                item(key = "smart_notification_reply_banner") {
                    SmartNotificationReplyBanner(
                        state = notificationReaderState,
                        isBangla = isBangla,
                        onUpdateDraft = onUpdateNotificationReplyDraft,
                        onVoiceDictateReply = onVoiceReplyNotification,
                        onConfirmSendReply = onConfirmSendNotificationReply,
                        onDismiss = onDismissNotificationBanner,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                    )
                }
            }

            // Compact Lock-Screen & Mood Sensor icon toggles are integrated into the tactical strip below
            // to keep the JARVIS Arc Reactor & 3D Wireframe Iron Man Head cleanly centered in the middle HUD.

            // Error or Status Notification Banner
            if (hudState.errorBanner != null || hudState.statusToast != null) {
                item(key = "hud_banner") {
                    val bannerText = hudState.errorBanner ?: hudState.statusToast.orEmpty()
                    val isQuietRestingNotice = bannerText.contains("All Gemini keys resting", ignoreCase = true) ||
                        bannerText.contains("Gemini TTS HTTP 429", ignoreCase = true)
                    val isErr = hudState.errorBanner != null && !isQuietRestingNotice
                    if (isQuietRestingNotice) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 2.dp)
                                .testTag("gemini_keys_resting_status"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = com.example.core.ai.GeminiKeyRotator.ALL_KEYS_RESTING_MESSAGE,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = HudTextSecondary
                                ),
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            IconButton(
                                onClick = onDismissBanner,
                                modifier = Modifier.size(26.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss resting status",
                                    tint = HudTextSecondary,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    } else {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = if (isErr) HudCrimsonAlert.copy(alpha = 0.2f) else HudEmerald.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, if (isErr) HudCrimsonAlert else HudEmerald)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = bannerText,
                                    style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary),
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = onDismissBanner,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Dismiss notice",
                                        tint = HudTextSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Brief HUD Volume Bar Feedback on voice volume adjustments
            hudState.hudVolumeFeedback?.let { volFeedback ->
                item(key = "hud_volume_feedback_bar") {
                    HudVolumeFeedbackBar(
                        feedback = volFeedback,
                        onDismiss = onDismissVolumeFeedback
                    )
                }
            }

            // 2. Centerpiece Arc Reactor + Toggleable 3D Wireframe Avatar + Side Mini Gauges
            item(key = "reactor_centerpiece") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        // Clean top tactical strip: [HUD+FACE] on left, [Girlfriend ❤️], [Holo-Canvas], [Mood Sensor] on right
                        val moodOn = settings.moodSensorEnabled
                        val gfActive = settings.assistantPersonality == "GIRLFRIEND"
                        val moodPaused = moodOn && hudState.moodSensor.isPausedBySafety
                        val moodAccent = when {
                            moodPaused -> palette.accentBright
                            moodOn -> palette.statusActive
                            else -> palette.primary
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = if (settings.avatarMode) palette.primary.copy(alpha = 0.18f) else palette.panelDark,
                                border = BorderStroke(1.dp, if (settings.avatarMode) palette.primary else palette.borderPrimary),
                                modifier = Modifier
                                    .testTag("toggle_avatar_button")
                                    .clickable { onToggleAvatarMode() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Face,
                                        contentDescription = stringResource(R.string.cd_toggle_avatar),
                                        tint = if (settings.avatarMode) palette.primaryBright else palette.textMuted,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = if (settings.avatarFullFocus) "3D FACE" else if (settings.avatarMode) "HUD+FACE" else "REACTOR",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = if (settings.avatarMode) palette.primaryBright else palette.textSecondary,
                                            fontSize = 10.sp
                                        ),
                                        maxLines = 1
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Box {
                                    HudMiniToggleIconButton(
                                        icon = Icons.Default.PlayArrow,
                                        isActive = ytStudioUnreadCount > 0,
                                        accentColor = Color(0xFFFF2B4A),
                                        contentDescription = "Open YouTube Viral Studio",
                                        testTagName = "yt_studio_home_shortcut",
                                        onClick = { onNavigateTab(JarvisTab.STUDIO) }
                                    )
                                    if (ytStudioUnreadCount > 0) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(top = 4.dp, end = 4.dp)
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFFFF2B4A))
                                        )
                                    }
                                }
                                HudMiniToggleIconButton(
                                    icon = Icons.Default.Favorite,
                                    isActive = gfActive,
                                    accentColor = JarvisGoldBright,
                                    contentDescription = if (gfActive) "Disable Girlfriend Mode" else "Enable Girlfriend Mode",
                                    testTagName = "girlfriend_mode_home_toggle",
                                    onClick = { onToggleGirlfriendMode(!gfActive) }
                                )
                                HudMiniToggleIconButton(
                                    icon = Icons.Default.GraphicEq,
                                    isActive = aiMasterState.isLiveActive || aiMasterState.isConnecting,
                                    accentColor = if (aiMasterState.isLiveActive) HudEmerald else ArcCyanBright,
                                    contentDescription = if (aiMasterState.isLiveActive) "End Live with JARVIS" else "Start Live with JARVIS",
                                    testTagName = "hud_ai_master_home_button",
                                    onClick = onToggleLiveWithJarvis
                                )
                                HudMiniToggleIconButton(
                                    icon = androidx.compose.material.icons.Icons.Default.ViewInAr,
                                    isActive = hudState.holoCanvas.isOpen,
                                    accentColor = palette.primaryBright,
                                    contentDescription = if (hudState.holoCanvas.isOpen) "Close Holo-Canvas" else "Open Holo-Canvas",
                                    testTagName = "holo_canvas_home_toggle",
                                    onClick = onToggleHoloCanvas
                                )
                                HudMiniToggleIconButton(
                                    icon = Icons.Default.Psychology,
                                    isActive = moodOn,
                                    accentColor = moodAccent,
                                    contentDescription = if (moodOn) "Mood Sensor ON" else "Mood Sensor OFF",
                                    testTagName = "mood_sensor_home_switch",
                                    onClick = { handleMoodSensorToggle(!moodOn) }
                                )
                            }
                        }

                        Spacer(Modifier.height(2.dp))

                        // Main Holographic Stage — Smooth Holographic Morph: Arc Reactor / 3D Face / Girlfriend Hologram <-> Inline Holo-Canvas
                        val showTopHoloBar = settings.holographicArchCaptionsEnabled
                        val topBarExtraHeight = if (showTopHoloBar) 24.dp else 0.dp
                        val isUserTalkingNow = (!hudState.liveSoul.isActive && hudState.reactorState == ReactorState.LISTENING) ||
                            (hudState.liveSoul.isActive &&
                                hudState.liveSoul.status == com.example.core.livesoul.LiveSoulStatus.LISTENING &&
                                (hudState.liveSoul.isUserVoiceDetected || hudState.liveSoul.inputAmplitude > 0.04f))
                        val activeUserVoiceEnergy = if (hudState.liveSoul.isActive) {
                            maxOf(hudState.liveSoul.inputAmplitude, hudState.audioLevel)
                        } else {
                            hudState.audioLevel
                        }
                        val activeJarvisSpeakEnergy = if (hudState.liveSoul.isActive) {
                            maxOf(hudState.liveSoul.outputAmplitude, hudState.audioLevel)
                        } else {
                            hudState.audioLevel
                        }
                        val stageHeight = when {
                            isHoloYouTubeMode -> 560.dp
                            hudState.holoCanvas.isOpen -> 485.dp
                            gfActive && settings.avatarFullFocus -> 392.dp + topBarExtraHeight
                            gfActive && settings.avatarMode -> 454.dp + topBarExtraHeight
                            settings.avatarMode && !settings.avatarFullFocus -> 380.dp + topBarExtraHeight
                            else -> 326.dp + topBarExtraHeight
                        }
                        AnimatedContent(
                            targetState = hudState.holoCanvas.isOpen,
                            transitionSpec = {
                                (fadeIn(tween(420)) + scaleIn(initialScale = 0.86f, animationSpec = tween(420)))
                                    .togetherWith(
                                        fadeOut(tween(340)) + scaleOut(targetScale = 0.88f, animationSpec = tween(340))
                                    )
                            },
                            label = "hud_center_stage_morph",
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(stageHeight)
                        ) { showHoloCanvas ->
                            if (showHoloCanvas) {
                                InlineHoloCanvasStage(
                                    state = hudState.holoCanvas,
                                    onSubmitPromptOrEdit = onSubmitHoloPrompt,
                                    onSilentVoiceClick = onHoloSilentVoiceClick,
                                    onSelectStyle = onSelectHoloStyle,
                                    onToggleArCamera = onToggleHoloArCamera,
                                    onSwitchCameraFacing = onSwitchHoloCameraFacing,
                                    onDetectCameraNow = onDetectHoloCameraNow,
                                    onToggleDetailsExpanded = onToggleHoloDetailsExpanded,
                                    onCameraFrameCaptured = onHoloCameraFrameCaptured,
                                    onSpeakText = onSpeakText,
                                    onSaveToGallery = onSaveHoloToGallery,
                                    onShareProjection = onShareHoloProjection,
                                    onClearMedia = onClearHoloMedia,
                                    onClose = onCloseHoloCanvas,
                                    onYouTubeTouchActiveChanged = { isYouTubeWebViewTouching = it },
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    // Pure, Shadow-Free Floating Holographic Text straight above the Iron Man logo
                                    if (showTopHoloBar) {
                                        HolographicArchCaptionsOverlay(
                                            captionText = hudState.activeArchCaptionText,
                                            isSpeaking = hudState.isJarvisSpeakingNow,
                                            audioLevel = hudState.audioLevel,
                                            enabled = settings.holographicArchCaptionsEnabled,
                                            fontSizeSp = settings.holographicCaptionSizeSp,
                                            hasBottomAvatar = settings.avatarMode && !settings.avatarFullFocus,
                                            captionUpdatedAtMs = hudState.captionUpdatedAtMs,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 2.dp)
                                        )
                                        Spacer(Modifier.height(2.dp))
                                    }

                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(1f),
                                        contentAlignment = Alignment.TopCenter
                                    ) {
                                        val reactorStageAlpha by animateFloatAsState(
                                            targetValue = if (hudState.stardustHologram.isActive) 0.24f else 1f,
                                            animationSpec = tween(450),
                                            label = "reactor_stardust_dim"
                                        )
                                        if (settings.avatarFullFocus) {
                                            if (gfActive) {
                                                HolographicGirlfriendAvatar(
                                                    reactorState = hudState.reactorState,
                                                    visemeLevel = hudState.visemeLevel,
                                                    visemeShape = hudState.visemeShape,
                                                    detectedMood = hudState.moodSensor.detectedMood,
                                                    reactorEffect = hudState.girlfriendReactorEffect,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(366.dp)
                                                        .align(Alignment.Center)
                                                        .alpha(reactorStageAlpha)
                                                )
                                            } else {
                                                HolographicAvatarCanvas(
                                                    reactorState = hudState.reactorState,
                                                    visemeLevel = hudState.visemeLevel,
                                                    visemeShape = hudState.visemeShape,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(274.dp)
                                                        .align(Alignment.Center)
                                                        .alpha(reactorStageAlpha)
                                                )
                                            }
                                        } else {
                                            ArcReactorCanvas(
                                                reactorState = hudState.reactorState,
                                                audioLevel = hudState.audioLevel,
                                                detectedMood = hudState.moodSensor.detectedMood,
                                                isUserSpeaking = isUserTalkingNow,
                                                voiceEnergy = activeUserVoiceEnergy,
                                                isJarvisSpeaking = hudState.isJarvisSpeakingNow,
                                                speakingEnergy = activeJarvisSpeakEnergy,
                                                modifier = Modifier
                                                    .padding(top = if (gfActive && settings.avatarMode) 4.dp else 8.dp)
                                                    .size(if (gfActive && settings.avatarMode) 196.dp else 268.dp)
                                                    .align(Alignment.TopCenter)
                                                    .alpha(reactorStageAlpha)
                                            )
                                            if (settings.avatarMode) {
                                                if (gfActive) {
                                                    // Full-bust animated Holographic Iron Man Girl right beneath the Arc Reactor
                                                    HolographicGirlfriendAvatar(
                                                        reactorState = hudState.reactorState,
                                                        visemeLevel = hudState.visemeLevel,
                                                        visemeShape = hudState.visemeShape,
                                                        detectedMood = hudState.moodSensor.detectedMood,
                                                        reactorEffect = hudState.girlfriendReactorEffect,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(294.dp)
                                                            .align(Alignment.BottomCenter)
                                                            .alpha(reactorStageAlpha)
                                                    )
                                                } else {
                                                    // Complete 3D Wireframe Face centered in exact 182dp proportions;
                                                    // full width lets female flowing hair & Aero Glow lip waveform sweep unclipped!
                                                    HolographicAvatarCanvas(
                                                        reactorState = hudState.reactorState,
                                                        visemeLevel = hudState.visemeLevel,
                                                        visemeShape = hudState.visemeShape,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(184.dp)
                                                            .align(Alignment.BottomCenter)
                                                            .alpha(reactorStageAlpha)
                                                    )
                                                }
                                            }
                                        }

                                        // 3D Stardust Particle Hologram rendered directly over the Iron Man Arc Reactor + Face stage
                                        com.example.ui.components.StardustHologramOverlay(
                                            state = hudState.stardustHologram,
                                            isJarvisSpeaking = hudState.isJarvisSpeakingNow,
                                            speakingEnergy = activeJarvisSpeakEnergy,
                                            onDismiss = onDismissStardustHologram,
                                            modifier = Modifier.matchParentSize()
                                        )

                                        // Iron Man Listening Light Effect — reactive sonar rings, visor side-arcs & live 9-bar voice equalizer
                                        IronManListeningLightOverlay(
                                            state = hudState.liveSoul,
                                            modifier = Modifier.matchParentSize()
                                        )

                                        // Left-Side Futuristic Live Mood Sensor Mini-Display (auto-activates when Mood Sensor is ON)
                                        androidx.compose.animation.AnimatedVisibility(
                                            visible = settings.moodSensorEnabled,
                                            enter = fadeIn(tween(260)) + scaleIn(initialScale = 0.85f, animationSpec = tween(260)),
                                            exit = fadeOut(tween(200)) + scaleOut(targetScale = 0.85f, animationSpec = tween(200)),
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(start = 6.dp, top = 8.dp)
                                        ) {
                                            HudLeftMoodSensorMiniDisplay(
                                                state = hudState.moodSensor,
                                                isGirlfriendMode = gfActive,
                                                isBangla = isBangla,
                                                onAttachPreview = onAttachMoodPreview,
                                                onDetachPreview = onDetachMoodPreview,
                                                onTapScanNow = onScanMoodNow
                                            )
                                        }

                                        // Left Flanking Energy Orb Gauge (clean, zero stray connector lines)
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .padding(start = 6.dp, bottom = 12.dp)
                                        ) {
                                            EnergyOrbMiniGauge(
                                                progress = hudState.telemetry.ramUsageFraction
                                            )
                                        }

                                        // Right Flanking Battery % + Lightning Bolt Gauge (clean, zero stray connector lines)
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(end = 6.dp, bottom = 8.dp)
                                        ) {
                                            BatteryBoltMiniGauge(
                                                batteryPercent = hudState.telemetry.batteryPercent
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2b. Built-in JARVIS Holographic Mini-Player Bar (active when playing local offline tracks)
            if (hudState.miniPlayer.isVisible && hudState.miniPlayer.currentTrack != null) {
                item(key = "holographic_mini_player_bar") {
                    HolographicMiniPlayerBar(
                        state = hudState.miniPlayer,
                        onTogglePlayPause = onToggleMiniPlayer,
                        onPrevious = onPrevMiniPlayer,
                        onNext = onNextMiniPlayer,
                        onSeek = onSeekMiniPlayer,
                        onClose = onCloseMiniPlayer
                    )
                }
            }

            if (aiMasterState.isLiveActive || aiMasterState.isConnecting) {
                item(key = "live_with_jarvis_hud_bar") {
                    HudGlassCard(
                        accentGold = aiMasterState.isExecutingAction,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp),
                        contentPadding = 12.dp
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(if (aiMasterState.isMicMuted) JarvisGold else HudEmerald)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "Live with JARVIS",
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            color = if (aiMasterState.isMicMuted) JarvisGoldBright else HudEmerald,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                    Text(
                                        text = aiMasterState.liveStatusText,
                                        style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = HudCrimsonAlert.copy(alpha = 0.2f),
                                border = BorderStroke(1.dp, HudCrimsonAlert),
                                modifier = Modifier
                                    .clickable { onToggleLiveWithJarvis() }
                                    .testTag("hud_live_jarvis_end_chip")
                            ) {
                                Text(
                                    text = "End",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        color = Color(0xFFFF8A9B),
                                        fontWeight = FontWeight.Bold
                                    ),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (aiMasterState.isMicMuted) JarvisGold.copy(alpha = 0.22f) else HudDeepSpace,
                                border = BorderStroke(1.dp, if (aiMasterState.isMicMuted) JarvisGold else HudBorderCyan),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onToggleLiveMute() }
                                    .testTag("hud_live_jarvis_mute_chip")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (aiMasterState.isMicMuted) Icons.Default.MicOff else Icons.Default.Mic,
                                        contentDescription = null,
                                        tint = if (aiMasterState.isMicMuted) JarvisGoldBright else ArcCyanBright,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = if (aiMasterState.isMicMuted) "Unmute" else "Mute",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = if (aiMasterState.isMicMuted) JarvisGoldBright else HudTextPrimary,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (aiMasterState.isScreenSharing) HudEmerald.copy(alpha = 0.16f) else HudDeepSpace,
                                border = BorderStroke(1.dp, if (aiMasterState.isScreenSharing) HudEmerald else HudBorderCyan),
                                modifier = Modifier
                                    .weight(1.4f)
                                    .clickable { onToggleLiveScreenShare() }
                                    .testTag("hud_live_jarvis_share_chip")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (aiMasterState.isScreenSharing) Icons.Default.StopScreenShare else Icons.Default.ScreenShare,
                                        contentDescription = null,
                                        tint = if (aiMasterState.isScreenSharing) HudEmerald else ArcCyanBright,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = if (aiMasterState.isScreenSharing) "Stop sharing screen" else "Share screen",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = HudTextPrimary,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Proactive Briefing Card (Bilingual Bangla / English)
            item(key = "proactive_briefing") {
                HudGlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    contentPadding = 12.dp
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = palette.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.proactive_briefing_title),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    color = palette.primaryBright,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                        if (hudState.isRefreshingBriefing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = palette.accent
                            )
                        } else {
                            IconButton(
                                onClick = onRefreshBriefing,
                                modifier = Modifier
                                    .size(34.dp)
                                    .testTag("refresh_briefing_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = stringResource(R.string.cd_refresh_briefing),
                                    tint = palette.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))

                    val defaultBriefing = if (isBangla) {
                        val bnCount = SystemMonitor.toBengaliDigits(pendingReminderCount.toString())
                        "${hudState.telemetry.greetingBengali}! আজ ${hudState.telemetry.dateBengali}।\n" +
                            "${settings.userCity}-এর লাইভ আবহাওয়া জানতে রিফ্রেশ ট্যাপ করুন।\n" +
                            "আপনার $bnCount টি রিমাইন্ডার সক্রিয় আছে।"
                    } else {
                        "${hudState.telemetry.greetingEnglish}, Sir! Today is ${hudState.telemetry.dateEnglish}.\n" +
                            "Tap refresh for live ${settings.userCity} weather briefing.\n" +
                            "You have $pendingReminderCount pending reminder(s) queued."
                    }

                    Text(
                        text = hudState.proactiveWeatherSummary.ifBlank { defaultBriefing },
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = HudTextPrimary,
                            textAlign = TextAlign.Center
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // 4. Quick Action Pill Chips (Bilingual HUD Quick Actions)
            item(key = "quick_actions_row") {
                val activeScheduledCount = remember(scheduledPhotoJobs) {
                    scheduledPhotoJobs.count {
                        it.status == ScheduledPhotoStatus.PENDING.name ||
                            it.status == ScheduledPhotoStatus.WAITING_FOR_UNLOCK.name ||
                            it.status == ScheduledPhotoStatus.SENDING.name
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HudQuickChip(
                        label = if (isBangla) "দোভাষী" else "Translator",
                        icon = Icons.Default.Translate,
                        highlighted = hudState.voiceTranslator.isActive,
                        tag = "quick_translator_chip",
                        onClick = { onToggleTranslatorMode(!hudState.voiceTranslator.isActive) }
                    )
                    HudQuickChip(
                        label = if (isBangla) "সিস্টেম রিপোর্ট" else "Diagnostics",
                        icon = Icons.Default.Memory,
                        highlighted = hudState.suitDiagnostics != null,
                        tag = "quick_diagnostics_chip",
                        onClick = onRunSuitDiagnostics
                    )
                    HudQuickChip(
                        label = if (isBangla) {
                            if (activeScheduledCount > 0) "ছবি শিডিউল ($activeScheduledCount)" else "ছবি শিডিউল"
                        } else {
                            if (activeScheduledCount > 0) "Schedule ($activeScheduledCount)" else "Schedule Photos"
                        },
                        icon = Icons.Default.ScheduleSend,
                        highlighted = activeScheduledCount > 0,
                        tag = "quick_schedule_photos_chip",
                        onClick = onOpenPhotoScheduler
                    )
                    HudQuickChip(
                        label = if (isBangla) "আবহাওয়া খবর" else "Weather",
                        icon = Icons.Default.WbSunny,
                        tag = "quick_weather_chip",
                        onClick = { onSendCommand("Weather report for ${settings.userCity}") }
                    )
                    HudQuickChip(
                        label = if (isBangla) "মেসেজ পাঠাও" else "Send Msg",
                        icon = Icons.AutoMirrored.Filled.Send,
                        tag = "quick_message_chip",
                        onClick = { onNavigateTab(JarvisTab.ACTIONS) }
                    )
                    HudQuickChip(
                        label = if (isBangla) "গুগল সার্চ" else "Web Search",
                        icon = Icons.Default.Search,
                        tag = "quick_search_chip",
                        onClick = { onSendCommand("Latest top technology & AI news today") }
                    )
                    HudQuickChip(
                        label = if (isBangla) "রুটিন চালান" else "Run Routine",
                        icon = Icons.Default.PlayArrow,
                        tag = "quick_routine_chip",
                        onClick = {
                            val first = routines.firstOrNull { it.isEnabled }
                            if (first != null) onRunRoutine(first) else onNavigateTab(JarvisTab.ACTIONS)
                        }
                    )
                    HudQuickChip(
                        label = if (hudState.flashlightOn) "Torch ON" else "Torch OFF",
                        icon = Icons.Default.FlashlightOn,
                        highlighted = hudState.flashlightOn,
                        tag = "quick_torch_chip",
                        onClick = { onToggleFlashlight(!hudState.flashlightOn) }
                    )
                    HudQuickChip(
                        label = if (isBangla) "হলো গ্যালারি" else "Holo Scan",
                        icon = Icons.Default.PhotoLibrary,
                        highlighted = hudState.hologramScanner.isActive,
                        tag = "quick_holo_gallery_chip",
                        onClick = { launchHoloGallery() }
                    )
                    HudQuickChip(
                        label = if (isBangla) "হলো ক্যামেরা" else "Holo Camera",
                        icon = Icons.Default.CameraAlt,
                        tag = "quick_holo_camera_chip",
                        onClick = { launchHoloCamera() }
                    )
                    HudQuickChip(
                        label = if (isBangla) "হোম অ্যাপস" else "Home Apps",
                        icon = Icons.Default.Apps,
                        tag = "quick_home_apps_chip",
                        onClick = {
                            onSendCommand(
                                if (isBangla) "আমার হোম স্ক্রিনে কী কী অ্যাপ আছে বলো"
                                else "What apps are on my home screen?"
                            )
                        }
                    )
                }
            }

            // 4a-1. Real-Time Two-Way Voice Translator HUD Panel ("দোভাষী মোড")
            if (hudState.voiceTranslator.isActive) {
                item(key = "voice_translator_hud_panel") {
                    VoiceTranslatorHudPanel(
                        state = hudState.voiceTranslator,
                        isListening = hudState.voiceState == VoiceState.LISTENING,
                        isBangla = isBangla,
                        onSelectPair = onSelectTranslatorPair,
                        onStartSpeakToTranslate = { requestOneShotMic() },
                        onTranslateTypedText = onTranslateTypedText,
                        onSpeakTranslation = onSpeakText,
                        onClose = { onToggleTranslatorMode(false) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                    )
                }
            }

            // 4a-2. Live Screen Assistant HUD Card
            hudState.liveScreenAssist?.let { screenCard ->
                item(key = "live_screen_assistant_${screenCard.timestamp}") {
                    LiveScreenAssistantCard(
                        data = screenCard,
                        isBangla = isBangla,
                        onSpeak = onSpeakText,
                        onDismiss = onDismissScreenAssist,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                    )
                }
            }

            // 4a-3. Suit Diagnostics Holographic Telemetry Card
            hudState.suitDiagnostics?.let { diagCard ->
                item(key = "suit_diagnostics_${diagCard.timestamp}") {
                    SuitDiagnosticsHudCard(
                        data = diagCard,
                        isBangla = isBangla,
                        onRefresh = onRunSuitDiagnostics,
                        onSpeak = onSpeakText,
                        onDismiss = onDismissSuitDiagnostics,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                    )
                }
            }

            // 4a-4. Daily Morning Briefing Cinematic HUD Card
            hudState.morningBriefing?.let { briefCard ->
                item(key = "morning_briefing_${briefCard.timestamp}") {
                    MorningBriefingHudCard(
                        data = briefCard,
                        isBangla = isBangla,
                        onSpeak = onSpeakText,
                        onDismiss = onDismissMorningBriefing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                    )
                }
            }

            // 4a. Holographic Photo Projection Screen & Gemini Vision Telemetry Panel (Main HUD)
            if (hudState.hologramScanner.isActive) {
                item(key = "holographic_photo_scanner") {
                    HolographicPhotoScannerPanel(
                        state = hudState.hologramScanner,
                        isSpeaking = hudState.voiceState == VoiceState.SPEAKING,
                        audioLevel = hudState.audioLevel,
                        isBanglaPreferred = isBangla,
                        onPickGallery = { launchHoloGallery() },
                        onCaptureCamera = { launchHoloCamera() },
                        onAskFollowUp = onAskHologramFollowUp,
                        onStartVoiceFollowUp = { requestOneShotMic() },
                        onSpeakSummary = onSpeakText,
                        onClose = onCloseHologramScanner,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                    )
                }
            }

            // 4b. Interactive Home Screen / Installed Apps Reader Card inside JARVIS Chat
            hudState.latestAppListCard?.let { appCard ->
                item(key = "app_list_reader_card_${appCard.timestamp}") {
                    AppListReaderCard(
                        data = appCard,
                        onLaunchApp = onLaunchApp,
                        onSpeakSummary = onSpeakText,
                        onEnableAccessibility = onOpenAccessibilitySettings,
                        onDismiss = onDismissAppListCard,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                    )
                }
            }

            // 5. Live Partial Voice Transcript & Streaming AI Response
            if (hudState.partialTranscript.isNotBlank() || hudState.isAiThinking || hudState.streamingReply.isNotBlank()) {
                item(key = "live_stream_card") {
                    HudGlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp),
                        accentGold = true,
                        contentPadding = 12.dp
                    ) {
                        if (hudState.partialTranscript.isNotBlank()) {
                            Text(
                                text = "VOICE CAPTURE: ${hudState.partialTranscript}",
                                style = MaterialTheme.typography.bodyMedium.copy(color = ArcCyanBright)
                            )
                        }
                        if (hudState.isAiThinking) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = JarvisGold
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (hudState.streamingReply.isBlank()) "Mark-LVII Neural Core synthesizing..." else "Streaming Grounded Response...",
                                    style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright)
                                )
                            }
                        }
                        if (hudState.streamingReply.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = hudState.streamingReply,
                                style = MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary)
                            )
                        }
                        if (hudState.streamingCitations.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            CitationChipRow(hudState.streamingCitations, onOpenUrl)
                        }
                    }
                }
            }

            // 6. Recent Conversation Stream (Last 6 turns in HUD)
            if (messages.isNotEmpty()) {
                item(key = "transcript_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "LIVE COMMS TRANSCRIPT",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = OrbitronFamily,
                                color = HudTextSecondary
                            )
                        )
                        if (hudState.voiceState == VoiceState.SPEAKING) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = HudCrimsonAlert.copy(alpha = 0.2f),
                                border = BorderStroke(1.dp, HudCrimsonAlert),
                                modifier = Modifier
                                    .testTag("stop_speaking_button")
                                    .clickable { onStopSpeaking() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Stop,
                                        contentDescription = stringResource(R.string.cd_stop_speaking),
                                        tint = HudCrimsonAlert,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("MUTE", style = MaterialTheme.typography.labelSmall.copy(color = HudCrimsonAlert))
                                }
                            }
                        }
                    }
                }

                items(
                    items = messages.takeLast(6),
                    key = { it.id }
                ) { msg ->
                    val isUser = msg.role == MessageRole.USER.name
                    val citations = remember(msg.citationsJson) { CitationSerializer.fromJson(msg.citationsJson) }
                    HudGlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp),
                        accentGold = !isUser,
                        contentPadding = 10.dp
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isUser) "COMMANDER" else "MARK-LVII // ${msg.mode}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (isUser) ArcCyan else JarvisGoldBright,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                            Row {
                                if (!isUser) {
                                    IconButton(
                                        onClick = { onSpeakText(msg.content) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.VolumeUp,
                                            contentDescription = stringResource(R.string.cd_speak_response),
                                            tint = ArcCyan,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { clipboard.setText(AnnotatedString(msg.content)) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = stringResource(R.string.cd_copy_text),
                                        tint = HudTextSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = msg.content,
                            style = MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary)
                        )
                        if (citations.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            CitationChipRow(citations, onOpenUrl)
                        }
                    }
                }
            }
        }

        // 7. Single Merged Silent Center LIVE SOUL Circular Toggle + Command Input Dock
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, palette.bgDeep.copy(alpha = 0.94f), palette.bgDeep)
                    )
                )
                .padding(horizontal = 14.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            VoiceMicGoldButton(
                liveSoulState = hudState.liveSoul,
                audioLevel = hudState.audioLevel,
                onClick = { launchLiveSoulSafely(fromEmpathyBanner = false) }
            )

            Spacer(Modifier.height(6.dp))

            // Command Input Bar + Quick Holo Photo Projection Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.panelDark.copy(alpha = 0.9f),
                    border = BorderStroke(1.dp, if (hudState.hologramScanner.isActive) palette.accent else palette.borderPrimary),
                    modifier = Modifier
                        .size(50.dp)
                        .testTag("dock_holo_photo_button")
                        .clickable { launchHoloGallery() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.PhotoLibrary,
                            contentDescription = "Project photo into Holographic Scanner",
                            tint = if (hudState.hologramScanner.isActive) palette.accentBright else palette.primaryBright,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }

                OutlinedTextField(
                    value = commandText,
                    onValueChange = {
                        commandText = it
                        if (it.isNotEmpty()) {
                            onPauseLiveSoulForTyping()
                        }
                    },
                    placeholder = {
                        Text(
                            text = stringResource(R.string.command_hint),
                            style = MaterialTheme.typography.bodyMedium.copy(color = palette.textMuted),
                            maxLines = 1
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.primary,
                        unfocusedBorderColor = palette.borderPrimary,
                        focusedContainerColor = palette.panelDark.copy(alpha = 0.9f),
                        unfocusedContainerColor = palette.panelDark.copy(alpha = 0.8f),
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary,
                        cursorColor = palette.accent
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (commandText.isNotBlank()) {
                                onSendCommand(commandText)
                                commandText = ""
                            }
                        }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 50.dp)
                        .onFocusChanged { focusState ->
                            if (focusState.isFocused) {
                                onPauseLiveSoulForTyping()
                            }
                        }
                        .testTag("command_input_field")
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.primary,
                    modifier = Modifier
                        .size(50.dp)
                        .testTag("send_command_button")
                        .clickable {
                            if (commandText.isNotBlank()) {
                                onSendCommand(commandText)
                                commandText = ""
                            }
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(R.string.cd_send_command),
                            tint = palette.bgDeep,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HudQuickChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tag: String,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    val palette = LocalJarvisPalette.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (highlighted) palette.accent.copy(alpha = 0.25f) else palette.panelDark.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, if (highlighted) palette.accent else palette.borderPrimary),
        modifier = Modifier
            .heightIn(min = 40.dp)
            .testTag(tag)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (highlighted) palette.accentBright else palette.primary,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    color = palette.textPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            )
        }
    }
}

@Composable
private fun HudMiniToggleIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isActive: Boolean,
    accentColor: Color,
    contentDescription: String,
    testTagName: String,
    onClick: () -> Unit
) {
    val palette = LocalJarvisPalette.current
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .testTag(testTagName)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = if (isActive) accentColor.copy(alpha = 0.24f) else palette.panelDark.copy(alpha = 0.92f),
            border = BorderStroke(
                width = if (isActive) 1.4.dp else 1.dp,
                color = if (isActive) accentColor else palette.borderPrimary
            ),
            modifier = Modifier.size(34.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = if (isActive) accentColor else palette.primaryBright.copy(alpha = 0.82f),
                    modifier = Modifier.size(17.dp)
                )
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 7.dp, end = 7.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(if (isActive) accentColor else palette.textMuted.copy(alpha = 0.5f))
                .border(1.dp, palette.bgDeep, CircleShape)
        )
    }
}
