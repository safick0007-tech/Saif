package com.example

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import com.example.core.ai.configureAppCheck
import com.example.core.media.LocalAudioLibrary
import com.example.core.voice.JarvisWakeWordService
import com.example.core.voice.WakeWordEvent
import com.example.core.voice.WakeWordServiceBridge
import com.example.data.ScheduledPhotoStatus
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.HudBackgroundContainer
import com.example.ui.components.IronManCinemaIntroOverlay
import com.example.ui.components.IslamicDeenHubDialog
import com.example.ui.components.PhotoSchedulerDialog
import com.example.ui.components.WhatsAppContactPickerDialog
import com.example.ui.screens.ActionsHubScreen
import com.example.ui.screens.AgentsScreen
import com.example.ui.screens.ControlDashboardScreen
import com.example.ui.screens.HudHomeScreen
import com.example.ui.screens.VaultScreen
import com.example.core.ytstudio.EXTRA_OPEN_YT_STUDIO
import com.example.core.ytstudio.EXTRA_YT_STUDIO_SUBTAB
import com.example.core.ytstudio.StudioSubTab
import com.example.ui.screens.YouTubeViralStudioScreen
import com.example.ui.theme.JarvisThemeModel
import com.example.ui.theme.LocalJarvisPalette
import com.example.ui.theme.MarkLviiTheme
import com.example.viewmodel.AgentSubTab
import com.example.viewmodel.JarvisTab
import com.example.viewmodel.JarvisViewModel
import com.example.viewmodel.YouTubeStudioViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    private val _pendingWakeEvent = MutableStateFlow<WakeWordEvent?>(null)
    private val pendingWakeEvent: StateFlow<WakeWordEvent?> = _pendingWakeEvent.asStateFlow()
    private val _pendingOpenStudioSubTab = MutableStateFlow<StudioSubTab?>(null)
    private val pendingOpenStudioSubTab: StateFlow<StudioSubTab?> = _pendingOpenStudioSubTab.asStateFlow()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Allow "Hey Jarvis" background wake-word service to wake screen & show over lock screen
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        // STEP 1: Safely check & initialize optional FirebaseApp + App Check off the main thread
        // so MainActivity's first SurfaceSyncGroup frame transaction is never delayed by IPC/disk I/O.
        val appCtx = applicationContext
        val launchIntentCopy = intent?.let { Intent(it) }
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (com.google.firebase.FirebaseApp.getApps(appCtx).isEmpty()) {
                    com.example.core.ai.FirebaseSafeGuard.safeInitialize(appCtx)
                }
                if (com.example.core.ai.FirebaseSafeGuard.isFirebaseAvailable(appCtx)) {
                    configureAppCheck(appCtx, launchIntentCopy)
                }
            } catch (_: Throwable) {
                // Silently continue in Direct REST mode without crashing or showing any Firebase error
            }
        }

        extractWakeIntent(intent)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        setContent {
            MarkLviiApp(
                pendingWakeEvent = pendingWakeEvent,
                onConsumeWakeEvent = { _pendingWakeEvent.value = null },
                pendingOpenStudioSubTab = pendingOpenStudioSubTab,
                onConsumeOpenStudio = { _pendingOpenStudioSubTab.value = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractWakeIntent(intent)
    }

    private fun extractWakeIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(JarvisWakeWordService.EXTRA_WAKE_WORD_TRIGGERED, false) == true) {
            val trailing = intent.getStringExtra(JarvisWakeWordService.EXTRA_WAKE_TRAILING_TEXT).orEmpty()
            intent.removeExtra(JarvisWakeWordService.EXTRA_WAKE_WORD_TRIGGERED)
            intent.removeExtra(JarvisWakeWordService.EXTRA_WAKE_TRAILING_TEXT)
            _pendingWakeEvent.value = WakeWordEvent(trailingCommand = trailing)
        }
        if (intent?.getBooleanExtra(EXTRA_OPEN_YT_STUDIO, false) == true) {
            val subRaw = intent.getStringExtra(EXTRA_YT_STUDIO_SUBTAB).orEmpty()
            val sub = runCatching { StudioSubTab.valueOf(subRaw) }.getOrDefault(StudioSubTab.INBOX)
            intent.removeExtra(EXTRA_OPEN_YT_STUDIO)
            intent.removeExtra(EXTRA_YT_STUDIO_SUBTAB)
            _pendingOpenStudioSubTab.value = sub
        }
    }
}

@Composable
private fun MarkLviiApp(
    pendingWakeEvent: StateFlow<WakeWordEvent?>,
    onConsumeWakeEvent: () -> Unit,
    pendingOpenStudioSubTab: StateFlow<StudioSubTab?>,
    onConsumeOpenStudio: () -> Unit,
    viewModel: JarvisViewModel = viewModel(),
    studioViewModel: YouTubeStudioViewModel = viewModel()
) {
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val selectedAgentSubTab by viewModel.selectedAgentSubTab.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val hudState by viewModel.hudState.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    val routines by viewModel.routines.collectAsStateWithLifecycle()
    val plugins by viewModel.plugins.collectAsStateWithLifecycle()
    val actionLogs by viewModel.actionLogs.collectAsStateWithLifecycle()
    val researchState by viewModel.researchState.collectAsStateWithLifecycle()
    val devState by viewModel.devState.collectAsStateWithLifecycle()
    val visionState by viewModel.visionState.collectAsStateWithLifecycle()
    val deviceHubState by viewModel.deviceHubState.collectAsStateWithLifecycle()
    val pendingConfirmation by viewModel.pendingConfirmation.collectAsStateWithLifecycle()
    val pendingWhatsAppChoice by viewModel.pendingWhatsAppChoice.collectAsStateWithLifecycle()
    val commsState by viewModel.commsState.collectAsStateWithLifecycle()
    val needsContactsPermissionPrompt by viewModel.needsContactsPermissionPrompt.collectAsStateWithLifecycle()
    val needsAudioPermissionPrompt by viewModel.needsAudioPermissionPrompt.collectAsStateWithLifecycle()
    val accessibilityState by viewModel.accessibilityState.collectAsStateWithLifecycle()
    val ttsEngineStatus by viewModel.ttsEngineStatus.collectAsStateWithLifecycle()
    val notificationReaderState by viewModel.notificationReaderState.collectAsStateWithLifecycle()
    val scheduledPhotoJobs by viewModel.scheduledPhotoJobs.collectAsStateWithLifecycle()
    val geminiKeyVerifyState by viewModel.geminiKeyVerifyState.collectAsStateWithLifecycle()
    val studioVoiceDirective by viewModel.studioVoiceDirective.collectAsStateWithLifecycle()
    val studioUiState by studioViewModel.uiState.collectAsStateWithLifecycle()
    val studioViralMessages by studioViewModel.viralMessages.collectAsStateWithLifecycle()
    val studioUnreadCount by studioViewModel.unreadViralCount.collectAsStateWithLifecycle()
    val studioScheduledUploads by studioViewModel.scheduledUploads.collectAsStateWithLifecycle()
    val openStudioSubTabEvent by pendingOpenStudioSubTab.collectAsStateWithLifecycle()
    val screenCastState by viewModel.screenCastState.collectAsStateWithLifecycle()

    val castContext = LocalContext.current
    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == android.app.Activity.RESULT_OK && data != null) {
            viewModel.onScreenCastPermissionGranted(result.resultCode, data)
        } else {
            viewModel.onScreenCastPermissionDenied()
        }
    }

    val launchMediaProjectionDialog: () -> Unit = {
        val mpm = castContext.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE)
            as? android.media.projection.MediaProjectionManager
        if (mpm != null) {
            runCatching {
                mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
            }.onFailure {
                viewModel.onScreenCastPermissionDenied()
            }
        } else {
            viewModel.onScreenCastPermissionDenied()
        }
    }

    val screenCastMicPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchMediaProjectionDialog()
        } else {
            viewModel.onScreenCastPermissionDenied()
        }
    }

    val requestStartScreenCast: () -> Unit = {
        val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(
            castContext,
            Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            launchMediaProjectionDialog()
        } else {
            screenCastMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Full-screen theatrical Iron Man lighting + Dolby 3D surround launch intro on every app open
    // (automatically bypassed if launched directly by a "Hey Jarvis" wake command or deep link)
    var showCinemaIntro by remember {
        val shouldPlayIntro = pendingWakeEvent.value == null && pendingOpenStudioSubTab.value == null
        // Immediately lock Live Soul auto-start BEFORE ON_RESUME fires so audio never overlaps
        viewModel.setCinemaIntroPlaying(shouldPlayIntro, immediate = !shouldPlayIntro)
        mutableStateOf(shouldPlayIntro)
    }

    LaunchedEffect(openStudioSubTabEvent) {
        val targetSub = openStudioSubTabEvent ?: return@LaunchedEffect
        showCinemaIntro = false
        viewModel.setCinemaIntroPlaying(false, immediate = true)
        onConsumeOpenStudio()
        viewModel.selectTab(JarvisTab.STUDIO)
        studioViewModel.selectSubTab(targetSub)
    }

    LaunchedEffect(studioVoiceDirective) {
        val dir = studioVoiceDirective ?: return@LaunchedEffect
        viewModel.consumeStudioVoiceDirective()
        studioViewModel.selectSubTab(dir.subTab)
        if (dir.autoTriggerAction) {
            when (dir.subTab) {
                StudioSubTab.INBOX -> studioViewModel.scanLiveViralTrends(
                    isAutoRadar = false,
                    speakCallback = { viewModel.speakText(it) }
                )
                StudioSubTab.AI_PROMPT -> studioViewModel.generateAtoZBlueprint(
                    topicOverride = dir.topic.takeIf { it.isNotBlank() },
                    speakCallback = { viewModel.speakText(it) }
                )
                StudioSubTab.CHANNEL_KIT -> studioViewModel.generateChannelKit(
                    speakCallback = { viewModel.speakText(it) }
                )
                else -> Unit
            }
        }
    }

    // Automatic runtime READ_CONTACTS request when user issues a WhatsApp command before granting Contacts
    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onContactsPermissionResult(granted)
    }
    LaunchedEffect(needsContactsPermissionPrompt) {
        if (needsContactsPermissionPrompt) {
            contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
        }
    }

    // Automatic runtime READ_MEDIA_AUDIO / READ_EXTERNAL_STORAGE request for local offline audio commands
    val audioLibraryPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onAudioPermissionResult(granted)
    }
    LaunchedEffect(needsAudioPermissionPrompt) {
        if (needsAudioPermissionPrompt) {
            audioLibraryPermissionLauncher.launch(LocalAudioLibrary.requiredAudioPermission())
        }
    }

    // Auto-start Live Soul silently once DataStore emits saved key/settings AND after cinema intro finishes
    // so Live Soul's voice never clashes with the Dolby 3D launch sound
    LaunchedEffect(settings.geminiApiKey, settings.autoStartLiveSoulOnOpen, selectedTab, showCinemaIntro) {
        if (!showCinemaIntro && selectedTab == JarvisTab.HUD && settings.autoStartLiveSoulOnOpen) {
            viewModel.tryAutoStartLiveSoulOnOpen()
        }
    }

    // Handle "Hey Jarvis" wake-word launch intents & live service bridge events
    val wakeEventFromIntent by pendingWakeEvent.collectAsStateWithLifecycle()
    LaunchedEffect(wakeEventFromIntent) {
        val evt = wakeEventFromIntent
        if (evt != null) {
            showCinemaIntro = false
            viewModel.setCinemaIntroPlaying(false, immediate = true)
            onConsumeWakeEvent()
            viewModel.onWakeWordActivated(evt.trailingCommand)
        }
    }
    LaunchedEffect(Unit) {
        WakeWordServiceBridge.wakeEvents.collect { evt ->
            showCinemaIntro = false
            viewModel.setCinemaIntroPlaying(false, immediate = true)
            viewModel.onWakeWordActivated(evt.trailingCommand)
        }
    }

    // Refresh permissions, bind/unbind Mood Sensor & auto-pause Live Soul strictly on ON_RESUME / ON_PAUSE / ON_STOP
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { owner, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    owner.lifecycleScope.launch {
                        yield()
                        viewModel.refreshAccessibilityStatus()
                        viewModel.refreshCommunicationPermissions()
                        viewModel.refreshScheduledPhotoState()
                        viewModel.refreshTacticalPermissions()
                        viewModel.attachMoodLifecycleOnResume(owner, cinemaIntroActive = showCinemaIntro)
                    }
                }
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP -> {
                    showCinemaIntro = false
                    viewModel.setCinemaIntroPlaying(false, immediate = true)
                    viewModel.onAppBackgroundedOnPause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onAppBackgroundedOnPause()
        }
    }

    // Immediately unbind Stealth Mood front camera if the screen locks
    DisposableEffect(context) {
        val lockReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> viewModel.onScreenLockStateChanged(true)
                    Intent.ACTION_USER_PRESENT -> viewModel.onScreenLockStateChanged(false)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching { context.registerReceiver(lockReceiver, filter) }
        onDispose {
            runCatching { context.unregisterReceiver(lockReceiver) }
        }
    }

    // Navigate back to HUD Home from secondary tabs on system back gesture
    BackHandler(enabled = selectedTab != JarvisTab.HUD) {
        viewModel.selectTab(JarvisTab.HUD)
    }

    val activeThemeModel = JarvisThemeModel.fromId(settings.selectedThemeModelId)

    MarkLviiTheme(themeModel = activeThemeModel) {
        val palette = LocalJarvisPalette.current

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavRail = maxWidth >= 680.dp

            HudBackgroundContainer {
                Scaffold(
                    containerColor = Color.Transparent,
                    contentWindowInsets = WindowInsets.safeDrawing,
                    bottomBar = {
                        if (!useNavRail) {
                            NavigationBar(
                                containerColor = palette.bgMid.copy(alpha = 0.96f),
                                tonalElevation = 0.dp
                            ) {
                                JarvisTab.entries.forEach { tab ->
                                    val selected = tab == selectedTab
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { viewModel.selectTab(tab) },
                                        icon = {
                                            if (tab == JarvisTab.STUDIO && studioUnreadCount > 0) {
                                                BadgedBox(
                                                    badge = {
                                                        Badge(containerColor = Color(0xFFFF2B4A)) {
                                                            Text(
                                                                text = if (studioUnreadCount > 9) "9+" else "$studioUnreadCount",
                                                                color = Color.White,
                                                                fontSize = 9.sp
                                                            )
                                                        }
                                                    }
                                                ) {
                                                    Icon(
                                                        imageVector = tabIcon(tab, selected),
                                                        contentDescription = tab.title
                                                    )
                                                }
                                            } else {
                                                Icon(
                                                    imageVector = tabIcon(tab, selected),
                                                    contentDescription = tab.title
                                                )
                                            }
                                        },
                                        label = {
                                            Text(
                                                text = tab.title,
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = if (tab == JarvisTab.STUDIO) Color(0xFFFF4D67) else palette.primaryBright,
                                            selectedTextColor = if (tab == JarvisTab.STUDIO) Color(0xFFFF4D67) else palette.primary,
                                            indicatorColor = if (tab == JarvisTab.STUDIO) Color(0x33FF2B4A) else palette.primary.copy(alpha = 0.18f),
                                            unselectedIconColor = palette.textMuted,
                                            unselectedTextColor = palette.textMuted
                                        ),
                                        modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                            .imePadding()
                    ) {
                        if (useNavRail) {
                            NavigationRail(
                                containerColor = palette.bgMid.copy(alpha = 0.95f),
                                modifier = Modifier.fillMaxHeight()
                            ) {
                                JarvisTab.entries.forEach { tab ->
                                    val selected = tab == selectedTab
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { viewModel.selectTab(tab) },
                                        icon = {
                                            if (tab == JarvisTab.STUDIO && studioUnreadCount > 0) {
                                                BadgedBox(
                                                    badge = {
                                                        Badge(containerColor = Color(0xFFFF2B4A)) {
                                                            Text(
                                                                text = if (studioUnreadCount > 9) "9+" else "$studioUnreadCount",
                                                                color = Color.White,
                                                                fontSize = 9.sp
                                                            )
                                                        }
                                                    }
                                                ) {
                                                    Icon(
                                                        imageVector = tabIcon(tab, selected),
                                                        contentDescription = tab.title
                                                    )
                                                }
                                            } else {
                                                Icon(
                                                    imageVector = tabIcon(tab, selected),
                                                    contentDescription = tab.title
                                                )
                                            }
                                        },
                                        label = {
                                            Text(tab.title, style = MaterialTheme.typography.labelSmall)
                                        },
                                        colors = NavigationRailItemDefaults.colors(
                                            selectedIconColor = if (tab == JarvisTab.STUDIO) Color(0xFFFF4D67) else palette.primaryBright,
                                            selectedTextColor = if (tab == JarvisTab.STUDIO) Color(0xFFFF4D67) else palette.primary,
                                            indicatorColor = if (tab == JarvisTab.STUDIO) Color(0x33FF2B4A) else palette.primary.copy(alpha = 0.20f),
                                            unselectedIconColor = palette.textMuted,
                                            unselectedTextColor = palette.textMuted
                                        ),
                                        modifier = Modifier.testTag("rail_tab_${tab.name.lowercase()}")
                                    )
                                }
                            }
                        }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        when (selectedTab) {
                            JarvisTab.HUD -> HudHomeScreen(
                                hudState = hudState,
                                accessibilityState = accessibilityState,
                                notificationReaderState = notificationReaderState,
                                commsState = commsState,
                                settings = settings,
                                messages = messages,
                                reminders = reminders,
                                routines = routines,
                                scheduledPhotoJobs = scheduledPhotoJobs,
                                onSendCommand = { viewModel.processCommand(it, fromVoice = false) },
                                onToggleLiveSoulCenter = { viewModel.toggleLiveSoulCenterButton() },
                                onPauseLiveSoulForTyping = { viewModel.pauseLiveSoulSilently("Paused while typing") },
                                onStartOneShotDictation = { viewModel.startVoiceListening() },
                                onToggleMoodSensor = { viewModel.toggleMoodSensor(it) },
                                onScanMoodNow = { viewModel.triggerImmediateMoodScan(speakResult = true) },
                                onAttachMoodPreview = { owner, surfaceProvider ->
                                    viewModel.attachHudMoodMiniPreview(owner, surfaceProvider)
                                },
                                onDetachMoodPreview = { viewModel.detachHudMoodMiniPreview() },
                                onToggleGirlfriendMode = { viewModel.toggleGirlfriendMode(it, speakGreeting = true) },
                                onOpenIslamicHub = { viewModel.openIslamicDeenHub(it) },
                                onOpenNewsSportsHub = { viewModel.openNewsSportsHub(it) },
                                onStartLiveSoul = { viewModel.startLiveSoulMode() },
                                onStopLiveSoul = { viewModel.stopLiveSoulMode() },
                                onToggleLiveSoulPiano = { viewModel.toggleLiveSoulAmbientPiano(it) },
                                onEmpathyStartLiveSoul = { viewModel.onEmpathyStartLiveSoulClicked() },
                                onEmpathyPlayMusic = { viewModel.onEmpathyPlayMusicClicked() },
                                onEmpathyImFine = { viewModel.onEmpathyImFineClicked() },
                                onExternalCameraBusy = { viewModel.setExternalVisionCameraBusy(it) },
                                onAnswerIncomingCall = { viewModel.answerIncomingCallNow() },
                                onStopSpeaking = { viewModel.stopSpeaking() },
                                onSpeakText = { viewModel.speakText(it) },
                                onToggleAvatarMode = {
                                    viewModel.updateSettings { s ->
                                        when {
                                            s.avatarMode && !s.avatarFullFocus -> s.copy(avatarFullFocus = true)
                                            s.avatarFullFocus -> s.copy(avatarMode = false, avatarFullFocus = false)
                                            else -> s.copy(avatarMode = true, avatarFullFocus = false)
                                        }
                                    }
                                },
                                onRefreshBriefing = { viewModel.refreshProactiveBriefing() },
                                onToggleFlashlight = { viewModel.toggleFlashlight(it) },
                                onRunRoutine = { viewModel.executeRoutine(it) },
                                onOpenUrl = { viewModel.openExternalUrl(it) },
                                onLaunchApp = { viewModel.launchApp(it) },
                                onOpenAccessibilitySettings = { viewModel.openAccessibilitySettings() },
                                onDismissAppListCard = { viewModel.dismissAppListCard() },
                                onHologramPickUri = { viewModel.scanHologramPhotoUri(it) },
                                onHologramCaptureBitmap = { viewModel.scanHologramPhotoBitmap(it) },
                                onAskHologramFollowUp = { viewModel.askHologramFollowUp(it) },
                                onCloseHologramScanner = { viewModel.closeHologramScanner() },
                                onToggleMiniPlayer = { viewModel.toggleMiniPlayerPlayPause() },
                                onNextMiniPlayer = { viewModel.nextMiniPlayerTrack() },
                                onPrevMiniPlayer = { viewModel.previousMiniPlayerTrack() },
                                onSeekMiniPlayer = { viewModel.seekMiniPlayer(it) },
                                onCloseMiniPlayer = { viewModel.closeMiniPlayer() },
                                onDismissVolumeFeedback = { viewModel.dismissVolumeFeedback() },
                                onOpenPhotoScheduler = { viewModel.openPhotoScheduler() },
                                onToggleTranslatorMode = { viewModel.toggleTranslatorMode(it) },
                                onSelectTranslatorPair = { viewModel.setTranslatorPair(it) },
                                onTranslateTypedText = { viewModel.translateSpokenInput(it) },
                                onRunSuitDiagnostics = { viewModel.runSuitDiagnostics() },
                                onDismissSuitDiagnostics = { viewModel.dismissSuitDiagnosticsCard() },
                                onDismissMorningBriefing = { viewModel.dismissMorningBriefingCard() },
                                onDismissScreenAssist = { viewModel.dismissScreenAssistCard() },
                                onUpdateNotificationReplyDraft = { viewModel.updateNotificationReplyDraft(it) },
                                onVoiceReplyNotification = { viewModel.startVoiceReplyForNotification() },
                                onConfirmSendNotificationReply = { viewModel.confirmSendNotificationDirectReply() },
                                onDismissNotificationBanner = { viewModel.dismissNotificationBanner() },
                                onToggleHoloCanvas = { viewModel.toggleHoloCanvasOpen() },
                                screenCastState = screenCastState,
                                onStartScreenCast = requestStartScreenCast,
                                onStopScreenCast = { viewModel.stopLiveScreenCast() },
                                onToggleScreenCastMute = { viewModel.toggleLiveScreenCastMute() },
                                onSelectHoloStyle = { viewModel.selectHoloCanvasStyle(it) },
                                onToggleHoloArCamera = { viewModel.toggleHoloCanvasArCamera(it) },
                                onSwitchHoloCameraFacing = { viewModel.switchHoloCameraFacing() },
                                onDetectHoloCameraNow = { viewModel.detectCurrentHoloCameraFrame() },
                                onToggleHoloDetailsExpanded = { viewModel.toggleHoloDetailsExpanded() },
                                onHoloCameraFrameCaptured = { viewModel.onHoloLiveCameraFrame(it) },
                                onSaveHoloToGallery = { idx -> viewModel.saveHoloCanvasToGallery(idx) },
                                onShareHoloProjection = { idx -> viewModel.shareHoloCanvasProjection(idx) },
                                onClearHoloMedia = { viewModel.clearHoloCanvasMedia() },
                                onCloseHoloCanvas = { viewModel.closeHoloCanvas() },
                                onSubmitHoloPrompt = { viewModel.submitHoloCanvasPrompt(it) },
                                onHoloSilentVoiceClick = { viewModel.toggleHoloCanvasSilentVoice() },
                                ytStudioUnreadCount = studioUnreadCount,
                                onNavigateTab = { viewModel.selectTab(it) },
                                onOpenVisionTab = {
                                    viewModel.selectAgentSubTab(AgentSubTab.VISION)
                                    viewModel.selectTab(JarvisTab.AGENTS)
                                },
                                onDismissBanner = { viewModel.dismissBanner() }
                            )

                            JarvisTab.STUDIO -> YouTubeViralStudioScreen(
                                uiState = studioUiState,
                                viralMessages = studioViralMessages,
                                unreadCount = studioUnreadCount,
                                scheduledUploads = studioScheduledUploads,
                                isAccessibilityReady = accessibilityState.isServiceConnected,
                                onSelectSubTab = { studioViewModel.selectSubTab(it) },
                                onDismissBanner = { studioViewModel.dismissBanner() },
                                onSaveProfile = { ch, niche, fmt, auto, hrs ->
                                    studioViewModel.saveChannelProfile(ch, niche, fmt, auto, hrs)
                                },
                                onScanLiveViralTrends = {
                                    studioViewModel.scanLiveViralTrends(
                                        isAutoRadar = false,
                                        speakCallback = { viewModel.speakText(it) }
                                    )
                                },
                                onUpdateBlueprintInput = { t, f -> studioViewModel.updateBlueprintInput(t, f) },
                                onGenerateBlueprint = { t, f ->
                                    studioViewModel.generateAtoZBlueprint(
                                        topicOverride = t,
                                        formatOverride = f,
                                        speakCallback = { viewModel.speakText(it) }
                                    )
                                },
                                onOpenBlueprintFromInbox = { studioViewModel.openBlueprintFromInbox(it) },
                                onDeleteInboxMessage = { studioViewModel.deleteMessage(it) },
                                onVideoPickedForCritic = { studioViewModel.onVideoPickedForCritic(it) },
                                onUpdateVideoGoalNote = { studioViewModel.updateVideoGoalNote(it) },
                                onAnalyzePickedVideo = {
                                    studioViewModel.analyzePickedVideo(
                                        speakCallback = { viewModel.speakText(it) }
                                    )
                                },
                                onGenerateViralRemake = {
                                    studioViewModel.generateViralRemakePrompt(
                                        speakCallback = { viewModel.speakText(it) }
                                    )
                                },
                                onOpenRemakeInBlueprint = { studioViewModel.openRemakeInBlueprintTab(it) },
                                onTransferBlueprintToScheduler = { studioViewModel.transferBlueprintToScheduler(it) },
                                onTransferVideoReportToScheduler = {
                                    studioUiState.activeVideoReport?.let {
                                        studioViewModel.transferVideoReportToScheduler(it)
                                    }
                                },
                                onVideoPickedForScheduler = { studioViewModel.onVideoPickedForScheduler(it) },
                                onUpdateSchedulerDraft = { studioViewModel.updateSchedulerDraft(it) },
                                onSelectPeakSlot = { studioViewModel.selectPeakSlot(it) },
                                onSaveScheduledPlan = {
                                    studioViewModel.saveScheduledVideoPlan(
                                        speakCallback = { viewModel.speakText(it) }
                                    )
                                },
                                onSendToYouTubeUpload = { studioViewModel.sendDraftToYouTubeUpload(it) },
                                onDeleteScheduledUpload = { studioViewModel.deleteScheduledUpload(it) },
                                onUpdateChannelNiche = { studioViewModel.updateChannelNicheInput(it) },
                                onGenerateChannelKit = {
                                    studioViewModel.generateChannelKit(
                                        speakCallback = { viewModel.speakText(it) }
                                    )
                                },
                                onLaunchGuidedChannelCreation = { studioViewModel.launchGuidedChannelCreation() },
                                onStartHandsFreeStudioPilot = { goal ->
                                    viewModel.startInAppTaskAgent(
                                        appQuery = "YouTube",
                                        goal = goal,
                                        speakResult = true
                                    )
                                },
                                onOpenAccessibilitySettings = { viewModel.openAccessibilitySettings() },
                                onSpeakText = { viewModel.speakText(it) }
                            )

                            JarvisTab.AGENTS -> AgentsScreen(
                                selectedSubTab = selectedAgentSubTab,
                                onSelectSubTab = { viewModel.selectAgentSubTab(it) },
                                researchState = researchState,
                                devState = devState,
                                visionState = visionState,
                                onRunResearch = { viewModel.runResearchAgent(it) },
                                onRunDevAgent = { task, lang, prompt ->
                                    viewModel.runDevAgent(task, lang, prompt)
                                },
                                onPickImageUri = { viewModel.loadImageAttachment(it) },
                                onCaptureBitmap = { viewModel.loadCapturedBitmap(it) },
                                onPickDocumentUri = { viewModel.loadDocumentAttachment(it) },
                                onAnalyzeAttachment = { viewModel.analyzeCurrentAttachment(it) },
                                onClearAttachment = { viewModel.clearAttachment() },
                                onSpeakText = { viewModel.speakText(it) },
                                onSaveToMemory = { cat, k, v -> viewModel.addMemory(cat, k, v) },
                                onOpenUrl = { viewModel.openExternalUrl(it) }
                            )

                            JarvisTab.ACTIONS -> ActionsHubScreen(
                                hudState = hudState,
                                hubState = deviceHubState,
                                accessibilityState = accessibilityState,
                                defaultCity = settings.userCity,
                                routines = routines,
                                reminders = reminders,
                                onToggleFlashlight = { viewModel.toggleFlashlight(it) },
                                onAdjustVolume = { viewModel.adjustVolume(it) },
                                onOpenSetting = { viewModel.openDeviceSetting(it) },
                                onLaunchApp = { viewModel.launchApp(it) },
                                onSendMessage = { ch, rcpt, subj, body ->
                                    viewModel.requestSendMessage(ch, rcpt, subj, body)
                                },
                                onLaunchYouTube = { viewModel.launchYouTube(it) },
                                onLaunchWebSearch = { viewModel.launchWebSearch(it) },
                                onFetchWeather = { viewModel.fetchWeatherCard(it) },
                                onFetchFlight = { viewModel.fetchFlightCard(it) },
                                onOpenUrl = { viewModel.openExternalUrl(it) },
                                onAccessibilityGlobal = { viewModel.performAccessibilityGlobal(it) },
                                onAccessibilityGesture = { viewModel.performAccessibilityGesture(it) },
                                onAccessibilityClick = { viewModel.performAccessibilityClick(it) },
                                onAccessibilityType = { viewModel.performAccessibilityTyping(it) },
                                onOpenAccessibilitySettings = { viewModel.openAccessibilitySettings() },
                                onRunRoutine = { viewModel.executeRoutine(it) },
                                onToggleRoutine = { viewModel.toggleRoutineEnabled(it) },
                                onSaveRoutine = { n, t, s -> viewModel.saveRoutine(n, t, s) },
                                onDeleteRoutine = { viewModel.requestDeleteRoutine(it) },
                                onCreateReminder = { t, n, ms, alarm ->
                                    viewModel.createReminder(t, n, ms, alarm)
                                },
                                onToggleReminder = { viewModel.toggleReminder(it) },
                                onDeleteReminder = { viewModel.requestDeleteReminder(it) },
                                onTestNotification = { viewModel.testReminderNotification() },
                                onScanAllAppGuides = { viewModel.scanAndExplainAllInstalledApps(speakSummary = true) },
                                onSelectAppGuide = { viewModel.selectAppGuideEntry(it) },
                                onStartInAppTask = { app, goal ->
                                    viewModel.startInAppTaskAgent(appQuery = app, goal = goal, speakResult = true)
                                },
                                onStopInAppTask = { viewModel.stopInAppTaskAgent(disablePilot = true) },
                                screenCastState = screenCastState,
                                onStartScreenCast = requestStartScreenCast,
                                onStopScreenCast = { viewModel.stopLiveScreenCast() },
                                onToggleScreenCastMute = { viewModel.toggleLiveScreenCastMute() },
                                onOpenAndGuideApp = { viewModel.openAndGuideAppScreen(it, speakResult = true) }
                            )

                            JarvisTab.VAULT -> VaultScreen(
                                memories = memories,
                                plugins = plugins,
                                logs = actionLogs,
                                onAddMemory = { cat, k, v -> viewModel.addMemory(cat, k, v) },
                                onUpdateMemory = { viewModel.updateMemory(it) },
                                onDeleteMemory = { viewModel.requestDeleteMemory(it) },
                                onClearAllMemories = { viewModel.requestClearAllMemories() },
                                onSavePlugin = { n, tr, act, pay -> viewModel.savePlugin(n, tr, act, pay) },
                                onTogglePlugin = { viewModel.togglePlugin(it) },
                                onDeletePlugin = { viewModel.deletePlugin(it) },
                                onTestPluginCommand = { phrase ->
                                    viewModel.selectTab(JarvisTab.HUD)
                                    viewModel.processCommand(phrase, fromVoice = false)
                                },
                                onUndoAction = { viewModel.undoAction(it) }
                            )

                            JarvisTab.CONTROL -> ControlDashboardScreen(
                                settings = settings,
                                accessibilityState = accessibilityState,
                                notificationReaderState = notificationReaderState,
                                hasDndPolicyAccess = hudState.hasDndPolicyAccess,
                                commsState = commsState,
                                moodSensorState = hudState.moodSensor,
                                liveSoulState = hudState.liveSoul,
                                voiceCalibrationState = hudState.voiceCalibration,
                                canScheduleExactAlarms = hudState.photoScheduler.canScheduleExactAlarms,
                                pendingScheduledPhotoCount = scheduledPhotoJobs.count {
                                    it.status == ScheduledPhotoStatus.PENDING.name ||
                                        it.status == ScheduledPhotoStatus.WAITING_FOR_UNLOCK.name
                                },
                                ttsEngineStatus = ttsEngineStatus,
                                installedApps = deviceHubState.installedApps,
                                memoryCount = memories.size,
                                routineCount = routines.size,
                                pluginCount = plugins.size,
                                logCount = actionLogs.size,
                                geminiKeyVerifyState = geminiKeyVerifyState,
                                onUpdateSettings = { viewModel.updateSettings(it) },
                                onSaveAndVerifyGeminiKey = { key, model ->
                                    viewModel.saveAndVerifyGeminiKey(key, model)
                                },
                                onClearGeminiKey = { viewModel.clearGeminiKey() },
                                onToggleMoodSensor = { viewModel.toggleMoodSensor(it) },
                                onScanMoodNow = { viewModel.triggerImmediateMoodScan(speakResult = true) },
                                onToggleGirlfriendMode = { viewModel.toggleGirlfriendMode(it, speakGreeting = true) },
                                onOpenIslamicHub = { viewModel.openIslamicDeenHub(it) },
                                onOpenNewsSportsHub = { viewModel.openNewsSportsHub(it) },
                                onToggleNotificationReader = { viewModel.toggleSmartNotificationReader(it) },
                                onOpenNotificationAccessSettings = { viewModel.openNotificationListenerSettings() },
                                onOpenDndPolicySettings = { viewModel.openDndPolicySettings() },
                                onOpenMemoryVault = { viewModel.selectTab(JarvisTab.VAULT) },
                                onRunSuitDiagnostics = { viewModel.runSuitDiagnostics() },
                                onRunMorningBriefing = { viewModel.runDailyMorningBriefing() },
                                onStartLiveSoul = { viewModel.startLiveSoulMode() },
                                onStopLiveSoul = { viewModel.stopLiveSoulMode() },
                                onCalibrateVoiceGate = { viewModel.calibrateVoiceNoiseGate() },
                                onRecordOwnerVoiceSample = { viewModel.recordOwnerVoiceSample() },
                                onTestOwnerVoiceMatch = { viewModel.testOwnerVoiceMatch() },
                                onResetOwnerVoiceprint = { viewModel.resetOwnerVoiceprint() },
                                onToggleBackgroundWakeWord = { viewModel.toggleBackgroundWakeWordService(it) },
                                onRefreshMoodCameraPermission = { viewModel.refreshMoodCameraPermission() },
                                onOpenExactAlarmSettings = { viewModel.openExactAlarmSettings() },
                                onOpenPhotoScheduler = { viewModel.openPhotoScheduler() },
                                onOpenAccessibilitySettings = { viewModel.openAccessibilitySettings() },
                                onRefreshCommsPermissions = { viewModel.refreshCommunicationPermissions() },
                                onAddExcludedApp = { viewModel.addExcludedAccessibilityPackage(it) },
                                onRemoveExcludedApp = { viewModel.removeExcludedAccessibilityPackage(it) },
                                onTestVoice = { viewModel.testJarvisVoice(it) },
                                onPreviewArchCaptions = { sample ->
                                    viewModel.selectTab(JarvisTab.HUD)
                                    viewModel.testJarvisVoice(sample)
                                },
                                onExportJson = { onReady -> viewModel.exportAndShareSessionJson(onReady) },
                                onClearChatHistory = { viewModel.requestClearChatHistory() }
                            )
                        }
                    }
                }
            }

            if (hudState.photoScheduler.isDialogOpen) {
                PhotoSchedulerDialog(
                    state = hudState.photoScheduler,
                    jobs = scheduledPhotoJobs,
                    settings = settings,
                    accessibilityState = accessibilityState,
                    onScheduleJob = { uris, pkgs, rcpt, cap, triggerAt ->
                        viewModel.schedulePhotoJob(uris, pkgs, rcpt, cap, triggerAt)
                    },
                    onRunJobNow = { viewModel.runScheduledPhotoJobNow(it) },
                    onCancelJob = { viewModel.cancelScheduledPhotoJob(it) },
                    onDeleteJob = { viewModel.deleteScheduledPhotoJob(it) },
                    onOpenExactAlarmSettings = { viewModel.openExactAlarmSettings() },
                    onOpenAccessibilitySettings = { viewModel.openAccessibilitySettings() },
                    onDismiss = { viewModel.closePhotoScheduler() }
                )
            }

            pendingWhatsAppChoice?.let { choice ->
                WhatsAppContactPickerDialog(
                    choice = choice,
                    onSelect = { viewModel.selectWhatsAppContactCandidate(it) },
                    onDismiss = { viewModel.dismissWhatsAppContactChoice() }
                )
            }

            pendingConfirmation?.let { pending ->
                ConfirmActionDialog(
                    pending = pending,
                    onDismiss = { viewModel.dismissConfirmation() },
                    onConfirm = { viewModel.confirmAndExecutePending() }
                )
            }

            hudState.islamicHubOpenTab?.let { openTab ->
                IslamicDeenHubDialog(
                    initialTab = openTab,
                    onSpeakText = { viewModel.speakText(it) },
                    onAskGirlfriendToTeach = { prompt -> viewModel.askGirlfriendIslamicTopic(prompt) },
                    onDismiss = { viewModel.closeIslamicDeenHub() }
                )
            }

            hudState.newsSportsHubOpenTab?.let { openNewsTab ->
                com.example.ui.components.NewsAndSportsHubDialog(
                    initialTab = openNewsTab,
                    onSpeakText = { viewModel.speakText(it) },
                    onAskGirlfriendLive = { prompt -> viewModel.askGirlfriendNewsSportsTopic(prompt) },
                    onDismiss = { viewModel.closeNewsSportsHub() }
                )
            }
            }

            if (showCinemaIntro) {
                IronManCinemaIntroOverlay(
                    onFinished = {
                        showCinemaIntro = false
                        viewModel.setCinemaIntroPlaying(false)
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

private fun tabIcon(tab: JarvisTab, selected: Boolean): ImageVector = when (tab) {
    JarvisTab.HUD -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
    JarvisTab.STUDIO -> if (selected) Icons.Filled.PlayCircle else Icons.Outlined.PlayCircle
    JarvisTab.AGENTS -> if (selected) Icons.Filled.Psychology else Icons.Outlined.Psychology
    JarvisTab.ACTIONS -> if (selected) Icons.Filled.Bolt else Icons.Outlined.Bolt
    JarvisTab.VAULT -> if (selected) Icons.Filled.Memory else Icons.Outlined.Memory
    JarvisTab.CONTROL -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
}
