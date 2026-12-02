package com.example.ui.screens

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.InstalledAppItem
import com.example.core.accessibility.AccessibilitySafetyShield
import com.example.core.accessibility.AccessibilityShieldUiState
import com.example.core.livesoul.LiveSoulUiState
import com.example.core.mood.MoodSensorUiState
import com.example.core.notifications.NotificationReaderUiState
import com.example.core.voice.BackgroundListenStatus
import com.example.core.voice.LockScreenServiceUiState
import com.example.data.AssistantSettings
import com.example.ui.components.HandsFreeCommsSettingsCard
import com.example.ui.components.HolographicCaptionsSettingsCard
import com.example.ui.components.HudGlassCard
import com.example.ui.components.JarvisThemeStudioCard
import com.example.ui.components.JarvisVoiceStudioCard
import com.example.ui.components.LiveSoulSettingsCard
import com.example.ui.components.MoodSensorSettingsCard
import com.example.ui.components.MusicMediaSettingsCard
import com.example.ui.components.ScheduledPhotoSettingsCard
import com.example.ui.components.TacticalUpgradeSettingsCard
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
import com.example.ui.theme.LocalJarvisPalette
import com.example.ui.theme.OrbitronFamily
import com.example.viewmodel.CommunicationPermissionsState
import com.example.viewmodel.GeminiKeyVerifyUiState

@Composable
fun ControlDashboardScreen(
    settings: AssistantSettings,
    accessibilityState: AccessibilityShieldUiState,
    lockScreenState: LockScreenServiceUiState,
    notificationReaderState: NotificationReaderUiState,
    hasDndPolicyAccess: Boolean,
    commsState: CommunicationPermissionsState,
    moodSensorState: MoodSensorUiState,
    liveSoulState: LiveSoulUiState,
    canScheduleExactAlarms: Boolean,
    pendingScheduledPhotoCount: Int,
    ttsEngineStatus: String,
    installedApps: List<InstalledAppItem>,
    memoryCount: Int,
    routineCount: Int,
    pluginCount: Int,
    logCount: Int,
    geminiKeyVerifyState: GeminiKeyVerifyUiState,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onSaveAndVerifyGeminiKey: (String, String) -> Unit,
    onClearGeminiKey: () -> Unit,
    onToggleLockScreenMode: (Boolean) -> Unit,
    onToggleMoodSensor: (Boolean) -> Unit,
    onToggleNotificationReader: (Boolean) -> Unit,
    onOpenNotificationAccessSettings: () -> Unit,
    onOpenDndPolicySettings: () -> Unit,
    onOpenMemoryVault: () -> Unit,
    onRunSuitDiagnostics: () -> Unit,
    onRunMorningBriefing: () -> Unit,
    onStartLiveSoul: () -> Unit,
    onStopLiveSoul: () -> Unit,
    onRefreshMoodCameraPermission: () -> Unit,
    onOpenUnrestrictedBatterySettings: () -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    onOpenPhotoScheduler: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRefreshCommsPermissions: () -> Unit,
    onAddExcludedApp: (String) -> Unit,
    onRemoveExcludedApp: (String) -> Unit,
    onTestVoice: (String) -> Unit,
    onPreviewArchCaptions: (String) -> Unit,
    onExportJson: ((String) -> Unit) -> Unit,
    onClearChatHistory: () -> Unit
) {
    val palette = LocalJarvisPalette.current
    val clipboard = LocalClipboardManager.current
    var wakeWordInput by remember(settings.wakeWord) { mutableStateOf(settings.wakeWord) }
    var cityInput by remember(settings.userCity) { mutableStateOf(settings.userCity) }
    var geminiKeyInput by remember(settings.geminiApiKey) { mutableStateOf(settings.geminiApiKey) }
    var geminiModelInput by remember(settings.directGeminiModel) { mutableStateOf(settings.directGeminiModel) }
    var groqKeysInput by remember(settings.groqApiKeys) { mutableStateOf(settings.groqApiKeys) }
    var showGroqKeys by remember { mutableStateOf(false) }
    var openAiKeyInput by remember(settings.openAiApiKey) { mutableStateOf(settings.openAiApiKey) }
    var openAiModelInput by remember(settings.openAiModel) { mutableStateOf(settings.openAiModel) }
    var customExcludePkgInput by remember { mutableStateOf("") }
    var showBuiltInBlocklist by remember { mutableStateOf(false) }
    var exportedJsonPreview by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 680.dp)
            .padding(horizontal = 14.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "MARK-LVII CONTROL DASHBOARD",
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontFamily = OrbitronFamily,
                    color = palette.primary
                )
            )
            Text(
                text = "7-Model Theme Studio • Gemini Studio Voices • Dual-Brain Chat • Safety Shield",
                style = MaterialTheme.typography.bodySmall.copy(color = palette.textSecondary)
            )
        }

        // 00. 7-Model Animated Theme Studio + Auto-Matched Gemini Studio Voice Mapping + Test Voice
        item {
            JarvisThemeStudioCard(
                settings = settings,
                ttsEngineStatus = ttsEngineStatus,
                onUpdateSettings = onUpdateSettings,
                onTestVoiceOnHud = onPreviewArchCaptions
            )
        }

        // 0A. Dedicated GEMINI STUDIO VOICE ENGINE Card (10 Native Voices + Personality + Helmet HUD FX)
        item {
            JarvisVoiceStudioCard(
                settings = settings,
                ttsEngineStatus = ttsEngineStatus,
                onUpdateSettings = onUpdateSettings,
                onTestVoice = onPreviewArchCaptions
            )
        }

        // 0A-2. Live Soul Mode (Gemini Multimodal Live Native Audio) Settings Card
        item {
            LiveSoulSettingsCard(
                settings = settings,
                liveSoulState = liveSoulState,
                onUpdateSettings = onUpdateSettings,
                onStartLiveSoul = onStartLiveSoul,
                onStopLiveSoul = onStopLiveSoul
            )
        }

        // 0A-3. Glossy Curved Holographic Live Captions Settings Card (Toggle ON/OFF + Size Slider)
        item {
            HolographicCaptionsSettingsCard(
                settings = settings,
                onUpdateSettings = onUpdateSettings,
                onPreviewCaption = onPreviewArchCaptions
            )
        }

        // 0B. Battery-Smart Lock-Screen Standby & Unrestricted Battery Card
        item {
            val lockActive = settings.lockScreenListeningEnabled || lockScreenState.isServiceRunning
            val isUnrestricted = lockScreenState.isBatteryUnrestricted
            HudGlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.BatteryChargingFull,
                            contentDescription = null,
                            tint = if (isUnrestricted) HudEmerald else JarvisGoldBright,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "LOCK-SCREEN STANDBY & BATTERY",
                            style = MaterialTheme.typography.labelLarge.copy(color = ArcCyanBright)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isUnrestricted) HudEmerald.copy(alpha = 0.2f) else JarvisGold.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, if (isUnrestricted) HudEmerald else JarvisGold),
                        modifier = Modifier.testTag("battery_optimization_status_badge")
                    ) {
                        Text(
                            text = if (isUnrestricted) "UNRESTRICTED" else "OPTIMIZED",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = if (isUnrestricted) HudEmerald else JarvisGoldBright,
                                fontWeight = FontWeight.Bold
                            ),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Keeps '${settings.wakeWord}' listening active with screen off using a microphone Foreground Service, command-only PARTIAL_WAKE_LOCK, and automatic pause during calls or recordings.",
                    style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
                )

                Spacer(Modifier.height(6.dp))
                SettingToggleRow(
                    title = "Lock-Screen Wake Listening (${if (lockActive) "ON" else "OFF"})",
                    checked = lockActive,
                    onCheckedChange = { onToggleLockScreenMode(it) }
                )

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = HudDeepSpace,
                    border = BorderStroke(1.dp, HudBorderCyan),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "STATUS: ${lockScreenState.statusMessage} • Lock-Screen Guard: Time/Weather/Q&A allowed; private apps, messages & UI clicks blocked until unlocked.",
                        style = MaterialTheme.typography.labelSmall.copy(color = HudTextPrimary),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }

                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onOpenUnrestrictedBatterySettings,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isUnrestricted) HudEmerald else JarvisGold,
                        contentColor = HudDeepSpace
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("unrestricted_battery_button")
                ) {
                    Icon(Icons.Default.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isUnrestricted) {
                            "Battery Usage: Unrestricted (Configured)"
                        } else {
                            "Set Battery Usage to Unrestricted"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // 0B-2. Hands-Free Voice Call Answering & WhatsApp Auto-Sender Card
        item {
            HandsFreeCommsSettingsCard(
                settings = settings,
                commsState = commsState,
                accessibilityState = accessibilityState,
                onUpdateSettings = onUpdateSettings,
                onPermissionsUpdated = onRefreshCommsPermissions,
                onOpenAccessibilitySettings = onOpenAccessibilitySettings
            )
        }

        // 0B-3. Voice-Activated Music & Media Controller Card
        item {
            MusicMediaSettingsCard(
                settings = settings,
                commsState = commsState,
                accessibilityState = accessibilityState,
                onUpdateSettings = onUpdateSettings,
                onPermissionsUpdated = onRefreshCommsPermissions,
                onOpenAccessibilitySettings = onOpenAccessibilitySettings
            )
        }

        // 0B-4. Stealth Mood & Empathy Sensor Card (Preview-less CameraX + ML Kit + Gemini Vision)
        item {
            MoodSensorSettingsCard(
                settings = settings,
                moodState = moodSensorState,
                onToggleMoodSensor = onToggleMoodSensor,
                onUpdateSettings = onUpdateSettings,
                onRefreshPermission = onRefreshMoodCameraPermission
            )
        }

        // 0B-5. Multi-Platform Scheduled Photo Sender & Lock-Screen Voice Unlock Alert Card
        item {
            ScheduledPhotoSettingsCard(
                settings = settings,
                canScheduleExactAlarms = canScheduleExactAlarms,
                pendingJobsCount = pendingScheduledPhotoCount,
                accessibilityState = accessibilityState,
                onUpdateSettings = onUpdateSettings,
                onOpenExactAlarmSettings = onOpenExactAlarmSettings,
                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                onOpenPhotoScheduler = onOpenPhotoScheduler
            )
        }

        // 0B-6. Mark-LVII Tactical Upgrade Pack (Notification Reader, DND Ringer, Memory Vault, Diagnostics, Morning Brief)
        item {
            TacticalUpgradeSettingsCard(
                settings = settings,
                notificationState = notificationReaderState,
                hasDndPolicyAccess = hasDndPolicyAccess,
                memoryCount = memoryCount,
                onToggleNotificationReader = onToggleNotificationReader,
                onOpenNotificationAccessSettings = onOpenNotificationAccessSettings,
                onOpenDndPolicySettings = onOpenDndPolicySettings,
                onOpenMemoryVault = onOpenMemoryVault,
                onRunSuitDiagnostics = onRunSuitDiagnostics,
                onRunMorningBriefing = onRunMorningBriefing
            )
        }

        // 0C. Dedicated Accessibility & Safety Shield Card
        item {
            HudGlassCard(accentGold = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = JarvisGoldBright,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "ACCESSIBILITY & SAFETY SHIELD",
                            style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (accessibilityState.isOperational) HudEmerald.copy(alpha = 0.2f) else HudCrimsonAlert.copy(alpha = 0.18f),
                        border = BorderStroke(1.dp, if (accessibilityState.isOperational) HudEmerald else HudCrimsonAlert),
                        modifier = Modifier.testTag("accessibility_live_status_badge")
                    ) {
                        Text(
                            text = if (accessibilityState.isOperational) "ENABLED" else "DISABLED",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = if (accessibilityState.isOperational) HudEmerald else HudCrimsonAlert,
                                fontWeight = FontWeight.Bold
                            ),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Privacy-first hands-free UI control (Back, Home, Recents, Notifications, Screenshot, Scroll, Tap-by-Text, Typing Assist). Immediately pauses on all banking, UPI, wallet, payment, and password apps.",
                    style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
                )

                if (accessibilityState.safetyShieldActive) {
                    Spacer(Modifier.height(6.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = JarvisGold.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, JarvisGold)
                    ) {
                        Text(
                            text = accessibilityState.safetyShieldReason.ifBlank {
                                AccessibilitySafetyShield.FINANCIAL_SHIELD_STATUS
                            },
                            style = MaterialTheme.typography.labelSmall.copy(color = JarvisGoldBright),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onOpenAccessibilitySettings,
                    colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("open_accessibility_settings_button")
                ) {
                    Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Open Android Accessibility Settings", fontWeight = FontWeight.Bold)
                }

                Spacer(Modifier.height(10.dp))

                // Hardcoded Financial / UPI Blocklist Inspector
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showBuiltInBlocklist = !showBuiltInBlocklist }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Lock, contentDescription = null, tint = HudEmerald, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Hardcoded Financial & UPI Shield (Always On)",
                            style = MaterialTheme.typography.labelMedium.copy(color = HudEmerald)
                        )
                    }
                    Text(
                        text = if (showBuiltInBlocklist) "HIDE" else "VIEW",
                        style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright)
                    )
                }

                if (showBuiltInBlocklist) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = HudDeepSpace,
                        border = BorderStroke(1.dp, HudEmerald.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            AccessibilitySafetyShield.displaySummaryForHardcodedShield().forEach { (appLabel, pkgPattern) ->
                                Text(
                                    text = "• $appLabel — $pkgPattern",
                                    style = MaterialTheme.typography.labelSmall.copy(color = HudTextPrimary)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = "CUSTOM EXCLUDED APPS (${settings.excludedAccessibilityPackages.size})",
                    style = MaterialTheme.typography.labelMedium.copy(color = ArcCyanBright)
                )
                Spacer(Modifier.height(4.dp))

                // Add custom package input
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = customExcludePkgInput,
                        onValueChange = { customExcludePkgInput = it },
                        label = { Text("Block App Package (e.g., com.example.app)") },
                        singleLine = true,
                        colors = hudTextFieldColors(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("excluded_app_package_input")
                    )
                    Button(
                        onClick = {
                            onAddExcludedApp(customExcludePkgInput)
                            customExcludePkgInput = ""
                        },
                        enabled = customExcludePkgInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = JarvisGold, contentColor = HudDeepSpace),
                        modifier = Modifier.testTag("add_excluded_app_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add excluded app", modifier = Modifier.size(18.dp))
                    }
                }

                // Quick-add from installed apps on device
                val quickCandidates = remember(installedApps, settings.excludedAccessibilityPackages) {
                    installedApps.filter { app ->
                        app.packageName !in settings.excludedAccessibilityPackages &&
                            !AccessibilitySafetyShield.evaluatePackage(app.packageName).isBlocked
                    }.take(12)
                }
                if (quickCandidates.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Quick Block Installed App:",
                        style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        quickCandidates.forEach { app ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = HudDeepSpace,
                                border = BorderStroke(1.dp, HudBorderCyan),
                                modifier = Modifier.clickable { onAddExcludedApp(app.packageName) }
                            ) {
                                Text(
                                    text = "+ ${app.label}",
                                    style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }

                // Display user-excluded packages with remove buttons
                if (settings.excludedAccessibilityPackages.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        settings.excludedAccessibilityPackages.sorted().forEach { pkg ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = HudDeepSpace,
                                border = BorderStroke(1.dp, JarvisGold.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = pkg,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFamily,
                                            color = HudTextPrimary
                                        ),
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { onRemoveExcludedApp(pkg) },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remove $pkg from exclusions",
                                            tint = HudCrimsonAlert,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 1. Active Modules Status Grid
        item {
            HudGlassCard {
                Text(
                    text = "ACTIVE ARCHITECTURE MODULES (dashboard)",
                    style = MaterialTheme.typography.labelLarge.copy(color = ArcCyanBright)
                )
                Spacer(Modifier.height(8.dp))
                val resolvedDirectGeminiKey = com.example.core.ai.FirebaseSafeGuard.resolveDirectGeminiApiKey(settings.geminiApiKey)
                val firebaseReady = com.example.core.ai.FirebaseSafeGuard.isFirebaseAvailable()
                val groqKeysCount = com.example.core.ai.GroqChatClient.parseApiKeys(settings.groqApiKeys).size
                val activeGeminiVoice = com.example.ui.theme.JarvisThemeModel.resolveEffectiveGeminiVoice(settings)
                val isGeminiVerified = geminiKeyVerifyState.isVerified ||
                    (settings.geminiKeyVerified && resolvedDirectGeminiKey.isNotBlank())
                val modules = listOf(
                    "Dual-Brain Chat (Groq Fast / Gemini 3.8)" to (
                        when {
                            settings.llmProvider == "OPENAI_CUSTOM" && settings.openAiApiKey.isNotBlank() -> "OPENAI"
                            groqKeysCount > 0 -> "GROQ FAST (${groqKeysCount}K)"
                            isGeminiVerified -> "VERIFIED • 3.8"
                            resolvedDirectGeminiKey.isNotBlank() -> "GEMINI REST"
                            firebaseReady -> "AUTO ONLINE"
                            else -> "ADD API KEY"
                        }
                    ),
                    "Google Search Grounding Tool" to "ONLINE",
                    "Accessibility & Financial Safety Shield" to (if (accessibilityState.isOperational) "ENABLED" else "DISABLED"),
                    "Gemini Studio Voice & Lip-Sync Engine" to (
                        when {
                            !settings.ttsEnabled -> "MUTED"
                            resolvedDirectGeminiKey.isNotBlank() -> "GEMINI • ${activeGeminiVoice.uppercase()}"
                            settings.androidTtsFallbackEnabled -> "ANDROID TTS"
                            else -> "ADD GEMINI KEY"
                        }
                    ),
                    "Lock-Screen Standby Service (mic FGS)" to (
                        when {
                            !lockScreenState.isServiceRunning && !settings.lockScreenListeningEnabled -> "OFF"
                            lockScreenState.status == BackgroundListenStatus.PAUSED_CALL ||
                                lockScreenState.status == BackgroundListenStatus.PAUSED_OTHER_MIC_APP -> "PAUSED"
                            else -> "ACTIVE"
                        }
                    ),
                    "Voice Call Answer (TelecomManager)" to (
                        when {
                            !settings.voiceCallAnswerEnabled -> "OFF"
                            commsState.hasAnswerPhoneCalls && commsState.hasReadPhoneState -> "ARMED"
                            else -> "NEEDS PERM"
                        }
                    ),
                    "WhatsApp Composer & Auto-Send" to (
                        when {
                            !commsState.hasReadContacts -> "NEEDS CONTACTS"
                            accessibilityState.isOperational -> "AUTO-SEND"
                            else -> "MANUAL SEND"
                        }
                    ),
                    "Music & Media Controller (YT / Local)" to (
                        when {
                            settings.localAudioPlayerMode == "BUILTIN_HUD" && commsState.hasAudioLibraryPermission -> "MINI-PLAYER"
                            commsState.hasAudioLibraryPermission -> "EXTERNAL"
                            else -> "STREAM ONLY"
                        }
                    ),
                    "Stealth Mood & Empathy Sensor" to (
                        when {
                            !settings.moodSensorEnabled -> "OFF"
                            moodSensorState.isPausedBySafety -> "PAUSED"
                            else -> moodSensorState.detectedMood.hudBadge
                        }
                    ),
                    "Scheduled Photo Sender ($pendingScheduledPhotoCount queued)" to (
                        if (canScheduleExactAlarms) "EXACT ALARM" else "NEEDS PERM"
                    ),
                    "Smart Notification Reader & Direct Reply" to (
                        when {
                            !settings.smartNotificationReaderEnabled -> "OFF"
                            notificationReaderState.isOperational -> "ACTIVE"
                            else -> "NEEDS ACCESS"
                        }
                    ),
                    "Live Screen Assistant & Two-Way Translator" to "ONLINE",
                    "Wake Word ('${settings.wakeWord}')" to (if (settings.handsFreeEnabled || settings.lockScreenListeningEnabled) "ARMED" else "READY"),
                    "Room Vault ($memoryCount Mem • $routineCount Rtn • $pluginCount Plg)" to "SYNCED",
                    "Security Confirmation Gate (confirm.py)" to (if (settings.confirmSensitiveActions) "ENFORCED" else "BYPASSED"),
                    "Action Audit & Undo Log ($logCount events)" to "LOGGING"
                )
                modules.forEach { (name, status) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (status == "BYPASSED" || status == "MUTED") JarvisGold else HudEmerald)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(name, style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary))
                        }
                        Text(
                            text = status,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = if (status == "ONLINE" || status == "ACTIVE" || status == "ARMED" || status == "ENFORCED") HudEmerald else JarvisGoldBright
                            )
                        )
                    }
                }
            }
        }

        // 2. Bilingual Voice, Wake Word & HUD Settings
        item {
            HudGlassCard(accentGold = true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.RecordVoiceOver, contentDescription = null, tint = JarvisGold, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("VOICE, WAKE WORD & LANGUAGE", style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright))
                }
                Spacer(Modifier.height(8.dp))

                Text("Language Mode", style = MaterialTheme.typography.labelMedium.copy(color = HudTextSecondary))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("AUTO" to "Auto (BN+EN)", "BN" to "বাংলা", "EN" to "English").forEach { (code, label) ->
                        FilterChip(
                            selected = settings.languageMode == code,
                            onClick = { onUpdateSettings { it.copy(languageMode = code) } },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ArcCyan.copy(alpha = 0.25f),
                                selectedLabelColor = ArcCyanBright
                            )
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = wakeWordInput,
                        onValueChange = { wakeWordInput = it },
                        label = { Text("Wake Word Phrase") },
                        singleLine = true,
                        colors = hudTextFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { onUpdateSettings { it.copy(wakeWord = wakeWordInput) } },
                        colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace)
                    ) {
                        Text("Save", fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(Modifier.height(8.dp))
                SettingToggleRow(
                    title = "Enable Spoken Voice Replies",
                    checked = settings.ttsEnabled,
                    onCheckedChange = { enabled -> onUpdateSettings { it.copy(ttsEnabled = enabled) } }
                )
            }
        }

        // 3. Safety Gate & Location Briefing
        item {
            HudGlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("SAFETY & PROACTIVE LOCATION", style = MaterialTheme.typography.labelLarge.copy(color = ArcCyanBright))
                }
                Spacer(Modifier.height(6.dp))
                SettingToggleRow(
                    title = "Confirm Sensitive Actions (SMS / Delete)",
                    checked = settings.confirmSensitiveActions,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(confirmSensitiveActions = c) } }
                )
                SettingToggleRow(
                    title = "Display 3D Holographic Face on HUD",
                    checked = settings.avatarMode,
                    onCheckedChange = { a -> onUpdateSettings { it.copy(avatarMode = a, avatarFullFocus = false) } }
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = cityInput,
                        onValueChange = { cityInput = it },
                        label = { Text("Home City (Proactive Weather)") },
                        singleLine = true,
                        colors = hudTextFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { onUpdateSettings { it.copy(userCity = cityInput) } },
                        colors = ButtonDefaults.buttonColors(containerColor = JarvisGold, contentColor = HudDeepSpace)
                    ) {
                        Text("Set", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 4. Direct Gemini REST API Key & Custom LLM Provider (No Firebase Required)
        item {
            HudGlassCard {
                val hasDirectKey = com.example.core.ai.FirebaseSafeGuard.resolveDirectGeminiApiKey(settings.geminiApiKey).isNotBlank()
                val hasBuildKey = com.example.core.ai.FirebaseSafeGuard.hasBuildConfigGeminiKey()
                val isGeminiActive = settings.llmProvider != "OPENAI_CUSTOM"

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Key, contentDescription = null, tint = JarvisGold, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("DIRECT GEMINI AI & LLM BRAIN", style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright))
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (hasDirectKey) {
                        if (settings.geminiApiKey.isNotBlank()) {
                            "Direct Gemini REST & Live WebSocket active using your saved key (zero Firebase dependency)."
                        } else {
                            "Direct Gemini REST & Live WebSocket active using build-configured GEMINI_API_KEY."
                        }
                    } else {
                        "Paste your free Gemini API key (AIza...) from Google AI Studio below so Voice, Mic, Vision & Live Soul work directly via REST on any phone without Firebase."
                    },
                    style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
                )
                Spacer(Modifier.height(8.dp))

                Text("Primary LLM Brain", style = MaterialTheme.typography.labelMedium.copy(color = ArcCyanBright))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = isGeminiActive,
                        onClick = { onUpdateSettings { it.copy(llmProvider = "GEMINI_DIRECT") } },
                        label = { Text("Gemini Direct REST") }
                    )
                    FilterChip(
                        selected = settings.llmProvider == "OPENAI_CUSTOM",
                        onClick = { onUpdateSettings { it.copy(llmProvider = "OPENAI_CUSTOM") } },
                        label = { Text("Custom OpenAI") }
                    )
                }

                if (isGeminiActive) {
                    val isKeyVerified = geminiKeyVerifyState.isVerified ||
                        (settings.geminiKeyVerified && settings.geminiApiKey.isNotBlank())

                    if (isKeyVerified) {
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = HudEmerald.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, HudEmerald.copy(alpha = 0.72f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("gemini_key_verified_badge")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Gemini key verified",
                                    tint = HudEmerald,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = geminiKeyVerifyState.statusMessage.ifBlank {
                                        "Verified — Key is valid. Live voice is available (Gemini 3.8 Live)"
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        color = HudEmerald,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                            }
                        }
                    } else if (geminiKeyVerifyState.isError && geminiKeyVerifyState.statusMessage.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = HudCrimsonAlert.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, HudCrimsonAlert.copy(alpha = 0.7f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("gemini_key_error_badge")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = "Gemini key verification error",
                                    tint = HudCrimsonAlert,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = geminiKeyVerifyState.statusMessage,
                                    style = MaterialTheme.typography.labelSmall.copy(color = HudCrimsonAlert)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = geminiKeyInput,
                        onValueChange = { geminiKeyInput = it },
                        label = { Text(if (hasBuildKey && geminiKeyInput.isBlank()) "Gemini API Key (Build Key Active — Override Optional)" else "Direct Gemini API Key (AIza...)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = hudTextFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("direct_gemini_api_key_input")
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = geminiModelInput,
                        onValueChange = { geminiModelInput = it },
                        label = { Text("Gemini Model Name (default: gemini-3.8-flash)") },
                        placeholder = { Text("gemini-3.8-flash") },
                        singleLine = true,
                        colors = hudTextFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("direct_gemini_model_input")
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("gemini-3.8-flash", "gemini-2.5-flash-lite", "gemini-3.8-flash-lite").forEach { preset ->
                            FilterChip(
                                selected = geminiModelInput.trim().removePrefix("models/").trim().equals(preset, ignoreCase = true),
                                onClick = { geminiModelInput = preset },
                                label = { Text(preset.removePrefix("gemini-")) }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val normalizedModel = geminiModelInput.trim()
                                    .removePrefix("models/")
                                    .trim()
                                    .ifBlank { "gemini-3.8-flash" }
                                val cleanKey = geminiKeyInput.trim()
                                geminiModelInput = normalizedModel
                                geminiKeyInput = cleanKey
                                onSaveAndVerifyGeminiKey(cleanKey, normalizedModel)
                            },
                            enabled = !geminiKeyVerifyState.isVerifying,
                            colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("save_direct_gemini_key_button")
                        ) {
                            if (geminiKeyVerifyState.isVerifying) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = HudDeepSpace
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Verifying...", fontWeight = FontWeight.Bold)
                            } else {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Save & Verify Gemini Key", fontWeight = FontWeight.Bold)
                            }
                        }
                        if (settings.geminiApiKey.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    geminiKeyInput = ""
                                    onClearGeminiKey()
                                },
                                enabled = !geminiKeyVerifyState.isVerifying,
                                modifier = Modifier.testTag("clear_direct_gemini_key_button")
                            ) {
                                Text("Clear", color = JarvisGoldBright)
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = openAiKeyInput,
                        onValueChange = { openAiKeyInput = it },
                        label = { Text("OpenAI API Key") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = hudTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = openAiModelInput,
                        onValueChange = { openAiModelInput = it },
                        label = { Text("OpenAI Model (e.g., gpt-4o-mini)") },
                        singleLine = true,
                        colors = hudTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            onUpdateSettings {
                                it.copy(
                                    openAiApiKey = openAiKeyInput,
                                    openAiModel = openAiModelInput
                                )
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = JarvisGold, contentColor = HudDeepSpace),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save OpenAI Key Locally", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // 4B. Optional Fast Chat — Groq API Key(s) (Ultra-Fast Dual-Brain with Multi-Key Rotation)
        item {
            val savedGroqKeys = com.example.core.ai.GroqChatClient.parseApiKeys(settings.groqApiKeys)
            val isGroqArmed = savedGroqKeys.isNotEmpty()
            HudGlassCard(accentGold = isGroqArmed) {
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
                            imageVector = Icons.Default.Bolt,
                            contentDescription = null,
                            tint = if (isGroqArmed) HudEmerald else JarvisGoldBright,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "FAST CHAT — GROQ API KEY(S)",
                            style = MaterialTheme.typography.labelLarge.copy(
                                color = if (isGroqArmed) HudEmerald else JarvisGoldBright
                            )
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isGroqArmed) HudEmerald.copy(alpha = 0.20f) else HudPanelDark,
                        border = BorderStroke(1.dp, if (isGroqArmed) HudEmerald else HudBorderCyan),
                        modifier = Modifier.testTag("groq_fast_chat_status_badge")
                    ) {
                        Text(
                            text = if (isGroqArmed) "ACTIVE • ${savedGroqKeys.size} KEY${if (savedGroqKeys.size > 1) "S" else ""}" else "OPTIONAL",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = if (isGroqArmed) HudEmerald else ArcCyanBright,
                                fontWeight = FontWeight.Bold
                            ),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Optional: Add one or more comma-separated Groq API keys (gsk_...) for ultra-fast Llama 3.3 70B text replies, automatically spoken by Gemini Studio Voice with shared conversation memory. Multiple keys auto-rotate on rate limits. Live Soul Mode always uses Gemini 3.8 Live directly.",
                    style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
                )

                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = groqKeysInput,
                    onValueChange = { groqKeysInput = it },
                    label = { Text("Fast Chat - Groq API Key(s) (comma-separated)") },
                    placeholder = { Text("gsk_key1, gsk_key2...") },
                    visualTransformation = if (showGroqKeys) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showGroqKeys = !showGroqKeys }) {
                            Icon(
                                imageVector = if (showGroqKeys) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showGroqKeys) "Hide Groq keys" else "Show Groq keys",
                                tint = ArcCyanBright
                            )
                        }
                    },
                    maxLines = 2,
                    colors = hudTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("groq_api_keys_input")
                )

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val cleaned = com.example.core.ai.GroqChatClient
                                .parseApiKeys(groqKeysInput)
                                .joinToString(", ")
                            groqKeysInput = cleaned
                            onUpdateSettings { it.copy(groqApiKeys = cleaned) }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isGroqArmed) HudEmerald else JarvisGold,
                            contentColor = HudDeepSpace
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("save_groq_api_keys_button")
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save Groq Key(s)", fontWeight = FontWeight.Bold)
                    }
                    if (isGroqArmed) {
                        OutlinedButton(
                            onClick = {
                                groqKeysInput = ""
                                onUpdateSettings { it.copy(groqApiKeys = "") }
                            },
                            modifier = Modifier.testTag("clear_groq_api_keys_button")
                        ) {
                            Text("Clear", color = JarvisGoldBright)
                        }
                    }
                }
            }
        }

        // 5. Session & Memory JSON Export + Maintenance
        item {
            HudGlassCard {
                Text(
                    text = "DATA EXPORT & MAINTENANCE",
                    style = MaterialTheme.typography.labelLarge.copy(color = ArcCyanBright)
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            onExportJson { json ->
                                clipboard.setText(AnnotatedString(json))
                                exportedJsonPreview = json
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("export_json_button")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export JSON", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onClearChatHistory,
                        border = BorderStroke(1.dp, HudCrimsonAlert),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("clear_chat_button")
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = HudCrimsonAlert, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clear Chat", color = HudCrimsonAlert)
                    }
                }
            }
        }
    }

    exportedJsonPreview?.let { json ->
        AlertDialog(
            onDismissRequest = { exportedJsonPreview = null },
            containerColor = HudPanelDark,
            title = { Text("Exported Session & Memory JSON", color = ArcCyanBright) },
            text = {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = HudDeepSpace,
                    border = BorderStroke(1.dp, HudBorderCyan)
                ) {
                    Text(
                        text = json.take(1600) + if (json.length > 1600) "\n... (full JSON copied & shared)" else "",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            color = HudTextPrimary
                        ),
                        modifier = Modifier.padding(10.dp)
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { exportedJsonPreview = null },
                    colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace)
                ) {
                    Text("Done", fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary),
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = HudDeepSpace,
                checkedTrackColor = ArcCyan
            )
        )
    }
}
