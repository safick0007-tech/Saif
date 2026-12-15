package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Wifi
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.accessibility.AccessibilityShieldUiState
import com.example.core.accessibility.SafeGestureDirection
import com.example.core.accessibility.SafeGlobalAction
import com.example.core.appagent.AppGuideEntry
import com.example.data.ReminderEntity
import com.example.data.RoutineEntity
import com.example.data.RoutineStep
import com.example.data.RoutineStepType
import com.example.ui.components.CitationChipRow
import com.example.ui.components.HudGlassCard
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudBorderGold
import com.example.ui.theme.HudCrimsonAlert
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudPanelDark
import com.example.ui.theme.HudTextMuted
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright
import com.example.ui.theme.OrbitronFamily
import com.example.viewmodel.DeviceHubState
import com.example.viewmodel.HudLiveState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ActionsSubSection(val label: String) {
    DEVICE("Device & Media"),
    ROUTINES("Routines"),
    REMINDERS("Reminders")
}

@Composable
fun ActionsHubScreen(
    hudState: HudLiveState,
    hubState: DeviceHubState,
    accessibilityState: AccessibilityShieldUiState,
    defaultCity: String,
    routines: List<RoutineEntity>,
    reminders: List<ReminderEntity>,
    onToggleFlashlight: (Boolean) -> Unit,
    onAdjustVolume: (Int) -> Unit,
    onOpenSetting: (String) -> Unit,
    onLaunchApp: (String) -> Unit,
    onSendMessage: (channel: String, recipient: String, subject: String, body: String) -> Unit,
    onLaunchYouTube: (String) -> Unit,
    onLaunchWebSearch: (String) -> Unit,
    onFetchWeather: (String) -> Unit,
    onFetchFlight: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onAccessibilityGlobal: (SafeGlobalAction) -> Unit,
    onAccessibilityGesture: (SafeGestureDirection) -> Unit,
    onAccessibilityClick: (String) -> Unit,
    onAccessibilityType: (String) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRunRoutine: (RoutineEntity) -> Unit,
    onToggleRoutine: (RoutineEntity) -> Unit,
    onSaveRoutine: (name: String, trigger: String, steps: List<RoutineStep>) -> Unit,
    onDeleteRoutine: (RoutineEntity) -> Unit,
    onCreateReminder: (title: String, note: String, triggerAtMillis: Long, isAlarm: Boolean) -> Unit,
    onToggleReminder: (ReminderEntity) -> Unit,
    onDeleteReminder: (ReminderEntity) -> Unit,
    onTestNotification: () -> Unit,
    onScanAllAppGuides: () -> Unit = {},
    onSelectAppGuide: (AppGuideEntry?) -> Unit = {},
    onStartInAppTask: (String, String) -> Unit = { _, _ -> },
    onStopInAppTask: () -> Unit = {},
    aiMasterState: com.example.core.screencast.AiMasterUiState = com.example.core.screencast.AiMasterUiState(),
    onLaunchAiMaster: () -> Unit = {},
    onToggleAiMasterVolumeShortcut: (Boolean) -> Unit = {},
    onOpenDefaultAssistantSettings: () -> Unit = {},
    onOpenAndGuideApp: (String?) -> Unit = {}
) {
    var selectedSection by rememberSaveable { mutableStateOf(ActionsSubSection.DEVICE) }
    var showCreateRoutineDialog by remember { mutableStateOf(false) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        onTestNotification()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 680.dp)
            .padding(horizontal = 14.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = "SMART ACTIONS & AUTOMATION",
            style = MaterialTheme.typography.headlineMedium.copy(
                fontFamily = OrbitronFamily,
                color = ArcCyan
            )
        )
        Text(
            text = "Device Control • Messaging • Media • Routines • Reminders",
            style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
        )
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ActionsSubSection.entries.forEach { sec ->
                val isSelected = sec == selectedSection
                FilterChip(
                    selected = isSelected,
                    onClick = { selectedSection = sec },
                    label = { Text(sec.label, style = MaterialTheme.typography.labelLarge) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ArcCyan.copy(alpha = 0.22f),
                        selectedLabelColor = ArcCyanBright,
                        containerColor = HudPanelDark,
                        labelColor = HudTextSecondary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = isSelected,
                        borderColor = HudBorderCyan,
                        selectedBorderColor = ArcCyan
                    ),
                    modifier = Modifier.testTag("actions_section_${sec.name.lowercase()}")
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        when (selectedSection) {
            ActionsSubSection.DEVICE -> DeviceAndMediaSection(
                hudState = hudState,
                hubState = hubState,
                accessibilityState = accessibilityState,
                defaultCity = defaultCity,
                onToggleFlashlight = onToggleFlashlight,
                onAdjustVolume = onAdjustVolume,
                onOpenSetting = onOpenSetting,
                onLaunchApp = onLaunchApp,
                onSendMessage = onSendMessage,
                onLaunchYouTube = onLaunchYouTube,
                onLaunchWebSearch = onLaunchWebSearch,
                onFetchWeather = onFetchWeather,
                onFetchFlight = onFetchFlight,
                onOpenUrl = onOpenUrl,
                onAccessibilityGlobal = onAccessibilityGlobal,
                onAccessibilityGesture = onAccessibilityGesture,
                onAccessibilityClick = onAccessibilityClick,
                onAccessibilityType = onAccessibilityType,
                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                onScanAllAppGuides = onScanAllAppGuides,
                onSelectAppGuide = onSelectAppGuide,
                onStartInAppTask = onStartInAppTask,
                onStopInAppTask = onStopInAppTask,
                aiMasterState = aiMasterState,
                onLaunchAiMaster = onLaunchAiMaster,
                onToggleAiMasterVolumeShortcut = onToggleAiMasterVolumeShortcut,
                onOpenDefaultAssistantSettings = onOpenDefaultAssistantSettings,
                onOpenAndGuideApp = onOpenAndGuideApp
            )
            ActionsSubSection.ROUTINES -> RoutinesSection(
                routines = routines,
                onRunRoutine = onRunRoutine,
                onToggleRoutine = onToggleRoutine,
                onDeleteRoutine = onDeleteRoutine,
                onOpenBuilder = { showCreateRoutineDialog = true }
            )
            ActionsSubSection.REMINDERS -> RemindersSection(
                reminders = reminders,
                onCreateReminder = onCreateReminder,
                onToggleReminder = onToggleReminder,
                onDeleteReminder = onDeleteReminder,
                onTestNotification = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        onTestNotification()
                    }
                }
            )
        }
    }

    if (showCreateRoutineDialog) {
        CreateRoutineDialog(
            onDismiss = { showCreateRoutineDialog = false },
            onSave = { name, trigger, steps ->
                onSaveRoutine(name, trigger, steps)
                showCreateRoutineDialog = false
            }
        )
    }
}

@Composable
private fun DeviceAndMediaSection(
    hudState: HudLiveState,
    hubState: DeviceHubState,
    accessibilityState: AccessibilityShieldUiState,
    defaultCity: String,
    onToggleFlashlight: (Boolean) -> Unit,
    onAdjustVolume: (Int) -> Unit,
    onOpenSetting: (String) -> Unit,
    onLaunchApp: (String) -> Unit,
    onSendMessage: (String, String, String, String) -> Unit,
    onLaunchYouTube: (String) -> Unit,
    onLaunchWebSearch: (String) -> Unit,
    onFetchWeather: (String) -> Unit,
    onFetchFlight: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onAccessibilityGlobal: (SafeGlobalAction) -> Unit,
    onAccessibilityGesture: (SafeGestureDirection) -> Unit,
    onAccessibilityClick: (String) -> Unit,
    onAccessibilityType: (String) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onScanAllAppGuides: () -> Unit,
    onSelectAppGuide: (AppGuideEntry?) -> Unit,
    onStartInAppTask: (String, String) -> Unit,
    onStopInAppTask: () -> Unit,
    aiMasterState: com.example.core.screencast.AiMasterUiState,
    onLaunchAiMaster: () -> Unit,
    onToggleAiMasterVolumeShortcut: (Boolean) -> Unit,
    onOpenDefaultAssistantSettings: () -> Unit,
    onOpenAndGuideApp: (String?) -> Unit
) {
    var volumeSlider by remember(hudState.mediaVolumePercent) {
        mutableFloatStateOf(hudState.mediaVolumePercent.toFloat())
    }
    var appFilter by rememberSaveable { mutableStateOf("") }
    var tapTargetText by rememberSaveable { mutableStateOf("") }
    var assistTypeText by rememberSaveable { mutableStateOf("") }
    var msgChannel by rememberSaveable { mutableStateOf("SMS") }
    var msgRecipient by rememberSaveable { mutableStateOf("") }
    var msgSubject by rememberSaveable { mutableStateOf("") }
    var msgBody by rememberSaveable { mutableStateOf("") }
    var mediaQuery by rememberSaveable { mutableStateOf("") }
    var weatherCity by rememberSaveable { mutableStateOf(defaultCity) }
    var flightQuery by rememberSaveable { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Hardware & System Settings Deck
        item {
            HudGlassCard {
                Text(
                    text = "SYSTEM & HARDWARE CONTROL (computer_settings)",
                    style = MaterialTheme.typography.labelLarge.copy(color = ArcCyanBright)
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SystemControlTile(
                        label = if (hudState.flashlightOn) "Torch ON" else "Torch OFF",
                        icon = Icons.Default.FlashlightOn,
                        active = hudState.flashlightOn,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("device_flashlight_button"),
                        onClick = { onToggleFlashlight(!hudState.flashlightOn) }
                    )
                    SystemControlTile(
                        label = "Wi-Fi",
                        icon = Icons.Default.Wifi,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("device_wifi_button"),
                        onClick = { onOpenSetting("wifi") }
                    )
                    SystemControlTile(
                        label = "Bluetooth",
                        icon = Icons.Default.Bluetooth,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("device_bt_button"),
                        onClick = { onOpenSetting("bluetooth") }
                    )
                    SystemControlTile(
                        label = "Display",
                        icon = Icons.Default.Brightness6,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("device_display_button"),
                        onClick = { onOpenSetting("brightness") }
                    )
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.VolumeUp, contentDescription = null, tint = JarvisGold, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Media Volume: ${volumeSlider.toInt()}%",
                        style = MaterialTheme.typography.labelMedium.copy(color = HudTextPrimary)
                    )
                }
                Slider(
                    value = volumeSlider,
                    onValueChange = { volumeSlider = it },
                    onValueChangeFinished = { onAdjustVolume(volumeSlider.toInt()) },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = JarvisGoldBright,
                        activeTrackColor = ArcCyan,
                        inactiveTrackColor = HudDeepSpace
                    )
                )
            }
        }

        // 1b. Hands-Free Accessibility UI Action Deck (JarvisAccessibilityService)
        item {
            HudGlassCard(accentGold = accessibilityState.safetyShieldActive) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.TouchApp, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "HANDS-FREE UI ACTIONS",
                            style = MaterialTheme.typography.labelLarge.copy(color = ArcCyanBright)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (accessibilityState.isOperational) HudEmerald.copy(alpha = 0.2f) else JarvisGold.copy(alpha = 0.2f),
                        border = BorderStroke(1.dp, if (accessibilityState.isOperational) HudEmerald else JarvisGold)
                    ) {
                        Text(
                            text = if (accessibilityState.isOperational) "ENABLED" else "DISABLED",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = if (accessibilityState.isOperational) HudEmerald else JarvisGoldBright
                            ),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                if (!accessibilityState.isOperational) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Enable JarvisAccessibilityService for voice-driven Back, Home, Notifications, Scrolling, Tap-by-Text, and Typing Assist (Banking/UPI apps strictly excluded).",
                        style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onOpenAccessibilitySettings,
                        border = BorderStroke(1.dp, JarvisGold),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = JarvisGold, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Enable Accessibility Service", color = JarvisGoldBright)
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                    Text("Global Actions", style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary))
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SafeGlobalAction.entries.forEach { act ->
                            OutlinedButton(
                                onClick = { onAccessibilityGlobal(act) },
                                border = BorderStroke(1.dp, HudBorderCyan),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("a11y_global_${act.name.lowercase()}")
                            ) {
                                Text(act.label, style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright))
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Text("Safe Gestures", style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary))
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SafeGestureDirection.entries.forEach { dir ->
                            OutlinedButton(
                                onClick = { onAccessibilityGesture(dir) },
                                border = BorderStroke(1.dp, HudBorderGold),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("a11y_gesture_${dir.name.lowercase()}")
                            ) {
                                Text(dir.label, style = MaterialTheme.typography.labelSmall.copy(color = JarvisGoldBright))
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = tapTargetText,
                            onValueChange = { tapTargetText = it },
                            label = { Text("Tap Button by Visible Text") },
                            placeholder = { Text("e.g., Search or Send") },
                            singleLine = true,
                            colors = hudTextFieldColors(),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onAccessibilityClick(tapTargetText) },
                            enabled = tapTargetText.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                            modifier = Modifier.testTag("a11y_tap_text_button")
                        ) {
                            Text("Tap", fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = assistTypeText,
                            onValueChange = { assistTypeText = it },
                            label = { Text("Assist Typing in Focused Field") },
                            singleLine = true,
                            colors = hudTextFieldColors(),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onAccessibilityType(assistTypeText) },
                            enabled = assistTypeText.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = JarvisGold, contentColor = HudDeepSpace),
                            modifier = Modifier.testTag("a11y_type_text_button")
                        ) {
                            Text("Type", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // 1.5 AI Master Instant Assistant (Google Gemini-Style) & Safe In-App Task Agent
        item {
            AppGuideAndTaskAgentCard(
                installedApps = hubState.installedApps,
                appGuide = hubState.appGuide,
                inAppAgent = hubState.inAppAgent,
                aiMasterState = aiMasterState,
                accessibilityState = accessibilityState,
                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                onLaunchApp = onLaunchApp,
                onScanAllAppGuides = onScanAllAppGuides,
                onSelectAppGuide = onSelectAppGuide,
                onStartInAppTask = onStartInAppTask,
                onStopInAppTask = onStopInAppTask,
                onLaunchAiMaster = onLaunchAiMaster,
                onToggleAiMasterVolumeShortcut = onToggleAiMasterVolumeShortcut,
                onOpenDefaultAssistantSettings = onOpenDefaultAssistantSettings,
                onOpenAndGuideApp = onOpenAndGuideApp
            )
        }

        // 2. Installed Apps Launcher (open_app)
        item {
            HudGlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Apps, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "INSTALLED APP LAUNCHER (open_app)",
                        style = MaterialTheme.typography.labelLarge.copy(color = ArcCyanBright)
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = appFilter,
                    onValueChange = { appFilter = it },
                    placeholder = { Text("Filter installed apps...") },
                    singleLine = true,
                    colors = hudTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("app_launcher_search")
                )
                Spacer(Modifier.height(8.dp))
                val filteredApps = remember(hubState.installedApps, appFilter) {
                    if (appFilter.isBlank()) hubState.installedApps.take(18)
                    else hubState.installedApps.filter {
                        it.label.contains(appFilter, ignoreCase = true)
                    }.take(18)
                }
                if (filteredApps.isEmpty()) {
                    Text(
                        text = "No matching launchable apps detected.",
                        style = MaterialTheme.typography.bodySmall.copy(color = HudTextMuted)
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        filteredApps.forEach { app ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = HudDeepSpace,
                                border = BorderStroke(1.dp, HudBorderCyan),
                                modifier = Modifier.clickable { onLaunchApp(app.label) }
                            ) {
                                Text(
                                    text = app.label,
                                    style = MaterialTheme.typography.labelMedium.copy(color = HudTextPrimary),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Communication Composer (send_message -> gated by core/confirm)
        item {
            HudGlassCard(accentGold = true) {
                Text(
                    text = "COMMUNICATION DISPATCHER (send_message)",
                    style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright)
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("SMS", "WHATSAPP", "EMAIL").forEach { ch ->
                        FilterChip(
                            selected = msgChannel == ch,
                            onClick = { msgChannel = ch },
                            label = { Text(ch) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = JarvisGold.copy(alpha = 0.28f),
                                selectedLabelColor = JarvisGoldBright
                            )
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = msgRecipient,
                    onValueChange = { msgRecipient = it },
                    label = { Text(if (msgChannel == "EMAIL") "Email Address" else "Phone Number / Contact") },
                    singleLine = true,
                    colors = hudTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("message_recipient_input")
                )
                if (msgChannel == "EMAIL") {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = msgSubject,
                        onValueChange = { msgSubject = it },
                        label = { Text("Subject") },
                        singleLine = true,
                        colors = hudTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = msgBody,
                    onValueChange = { msgBody = it },
                    label = { Text("Message Payload (Bangla or English)") },
                    minLines = 2,
                    colors = hudTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("message_body_input")
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { onSendMessage(msgChannel, msgRecipient, msgSubject, msgBody) },
                    enabled = msgBody.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = JarvisGold, contentColor = HudDeepSpace),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("send_message_dispatch_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Draft & Dispatch via $msgChannel", fontWeight = FontWeight.Bold)
                }
            }
        }

        // 4. Media & Web (youtube_video, web_search)
        item {
            HudGlassCard {
                Text(
                    text = "MEDIA & WEB LAUNCHER (youtube_video / web_search)",
                    style = MaterialTheme.typography.labelLarge.copy(color = ArcCyanBright)
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = mediaQuery,
                    onValueChange = { mediaQuery = it },
                    label = { Text("Video title, music, or web query") },
                    singleLine = true,
                    colors = hudTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onLaunchYouTube(mediaQuery) },
                        enabled = mediaQuery.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("youtube_launch_button")
                    ) {
                        Icon(Icons.Default.PlayCircle, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("YouTube", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { onLaunchWebSearch(mediaQuery) },
                        enabled = mediaQuery.isNotBlank(),
                        border = BorderStroke(1.dp, JarvisGold),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("web_search_launch_button")
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null, tint = JarvisGold, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Google Web", color = JarvisGoldBright)
                    }
                }
            }
        }

        // 5. Live Grounded Weather & Flight Finder Cards
        item {
            HudGlassCard {
                Text(
                    text = "WEATHER & FLIGHT INTEL (weather_report / flight_finder)",
                    style = MaterialTheme.typography.labelLarge.copy(color = ArcCyanBright)
                )
                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = weatherCity,
                        onValueChange = { weatherCity = it },
                        label = { Text("City for Weather") },
                        singleLine = true,
                        colors = hudTextFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { onFetchWeather(weatherCity) },
                        enabled = !hubState.isLoadingWeather,
                        colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                        modifier = Modifier.testTag("fetch_weather_button")
                    ) {
                        if (hubState.isLoadingWeather) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = HudDeepSpace)
                        } else {
                            Icon(Icons.Default.WbSunny, contentDescription = "Fetch Weather", modifier = Modifier.size(18.dp))
                        }
                    }
                }

                hubState.weatherCard?.let { card ->
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = HudDeepSpace,
                        border = BorderStroke(1.dp, HudBorderCyan)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(card.title, style = MaterialTheme.typography.labelLarge.copy(color = ArcCyanBright))
                            Spacer(Modifier.height(4.dp))
                            Text(card.body, style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary))
                            if (card.citations.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                CitationChipRow(card.citations, onOpenUrl)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = flightQuery,
                        onValueChange = { flightQuery = it },
                        label = { Text("Flight route or number (e.g., CCU to DEL)") },
                        singleLine = true,
                        colors = hudTextFieldColors(),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { onFetchFlight(flightQuery) },
                        enabled = flightQuery.isNotBlank() && !hubState.isLoadingFlight,
                        colors = ButtonDefaults.buttonColors(containerColor = JarvisGold, contentColor = HudDeepSpace),
                        modifier = Modifier.testTag("fetch_flight_button")
                    ) {
                        if (hubState.isLoadingFlight) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = HudDeepSpace)
                        } else {
                            Icon(Icons.Default.Flight, contentDescription = "Find Flights", modifier = Modifier.size(18.dp))
                        }
                    }
                }

                hubState.flightCard?.let { card ->
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = HudDeepSpace,
                        border = BorderStroke(1.dp, HudBorderGold)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(card.title, style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright))
                            Spacer(Modifier.height(4.dp))
                            Text(card.body, style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary))
                            if (card.citations.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                CitationChipRow(card.citations, onOpenUrl)
                            }
                        }
                    }
                }

                hubState.hubError?.let { err ->
                    Spacer(Modifier.height(6.dp))
                    Text(err, style = MaterialTheme.typography.bodySmall.copy(color = HudCrimsonAlert))
                }
            }
        }
    }
}

@Composable
private fun SystemControlTile(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (active) JarvisGold.copy(alpha = 0.25f) else HudDeepSpace,
        border = BorderStroke(1.dp, if (active) JarvisGold else HudBorderCyan),
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) JarvisGoldBright else ArcCyan,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(color = HudTextPrimary),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun RoutinesSection(
    routines: List<RoutineEntity>,
    onRunRoutine: (RoutineEntity) -> Unit,
    onToggleRoutine: (RoutineEntity) -> Unit,
    onDeleteRoutine: (RoutineEntity) -> Unit,
    onOpenBuilder: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Button(
                onClick = onOpenBuilder,
                colors = ButtonDefaults.buttonColors(containerColor = JarvisGold, contentColor = HudDeepSpace),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("create_routine_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Build Multi-Step Custom Routine", fontWeight = FontWeight.Bold)
            }
        }

        items(routines, key = { it.id }) { routine ->
            val steps = remember(routine.stepsJson) { RoutineStep.listFromJson(routine.stepsJson) }
            HudGlassCard(accentGold = routine.isEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = routine.name,
                            style = MaterialTheme.typography.titleMedium.copy(color = HudTextPrimary)
                        )
                        Text(
                            text = "Voice Trigger: \"${routine.triggerPhrase}\"",
                            style = MaterialTheme.typography.labelSmall.copy(color = JarvisGold)
                        )
                    }
                    Switch(
                        checked = routine.isEnabled,
                        onCheckedChange = { onToggleRoutine(routine) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = HudDeepSpace,
                            checkedTrackColor = ArcCyan
                        )
                    )
                }
                Spacer(Modifier.height(6.dp))
                steps.forEachIndexed { idx, step ->
                    Text(
                        text = "${idx + 1}. ${step.type.label}" + if (step.payload.isNotBlank()) " — ${step.payload}" else "",
                        style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onRunRoutine(routine) },
                        colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("run_routine_${routine.id}")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Execute Routine", fontWeight = FontWeight.Bold)
                    }
                    IconButton(onClick = { onDeleteRoutine(routine) }) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = stringResource(R.string.cd_delete_item),
                            tint = HudCrimsonAlert
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CreateRoutineDialog(
    onDismiss: () -> Unit,
    onSave: (String, String, List<RoutineStep>) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var trigger by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf(RoutineStepType.WEATHER) }
    var stepPayload by remember { mutableStateOf("") }
    val steps = remember { mutableStateListOf<RoutineStep>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HudPanelDark,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.AutoFixHigh, contentDescription = null, tint = JarvisGold)
                Spacer(Modifier.width(8.dp))
                Text("Routine Builder", color = JarvisGoldBright)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Routine Name") },
                    placeholder = { Text("e.g., Office Kickoff") },
                    singleLine = true,
                    colors = hudTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = trigger,
                    onValueChange = { trigger = it },
                    label = { Text("Voice Trigger Phrase") },
                    placeholder = { Text("e.g., start my day") },
                    singleLine = true,
                    colors = hudTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Add Steps:", style = MaterialTheme.typography.labelLarge.copy(color = ArcCyanBright))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RoutineStepType.entries.forEach { st ->
                        FilterChip(
                            selected = selectedType == st,
                            onClick = { selectedType = st },
                            label = { Text(st.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                if (selectedType == RoutineStepType.OPEN_APP || selectedType == RoutineStepType.AI_PROMPT || selectedType == RoutineStepType.WEATHER) {
                    OutlinedTextField(
                        value = stepPayload,
                        onValueChange = { stepPayload = it },
                        label = { Text("Optional Parameter (city / app / prompt)") },
                        singleLine = true,
                        colors = hudTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedButton(
                    onClick = {
                        steps.add(RoutineStep(selectedType, stepPayload.trim()))
                        stepPayload = ""
                    },
                    border = BorderStroke(1.dp, ArcCyan),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add Step (${steps.size} queued)", color = ArcCyanBright)
                }
                steps.forEachIndexed { idx, s ->
                    Text(
                        text = "${idx + 1}. ${s.type.label} ${if (s.payload.isNotBlank()) "(${s.payload})" else ""}",
                        style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, trigger, steps.toList()) },
                enabled = name.isNotBlank() && trigger.isNotBlank() && steps.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = JarvisGold, contentColor = HudDeepSpace)
            ) {
                Text("Save Routine", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("Cancel", color = HudTextSecondary)
            }
        }
    )
}

@Composable
private fun RemindersSection(
    reminders: List<ReminderEntity>,
    onCreateReminder: (String, String, Long, Boolean) -> Unit,
    onToggleReminder: (ReminderEntity) -> Unit,
    onDeleteReminder: (ReminderEntity) -> Unit,
    onTestNotification: () -> Unit
) {
    var title by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var delayMinutes by rememberSaveable { mutableIntStateOf(15) }
    var isAlarm by rememberSaveable { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.US) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            HudGlassCard(accentGold = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "SCHEDULE REMINDER / ALARM",
                        style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright)
                    )
                    OutlinedButton(
                        onClick = onTestNotification,
                        border = BorderStroke(1.dp, ArcCyan),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Test Alert", style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright))
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Reminder Title (English or বাংলা)") },
                    singleLine = true,
                    colors = hudTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("reminder_title_input")
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Optional Note") },
                    singleLine = true,
                    colors = hudTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(5 to "+5m", 15 to "+15m", 60 to "+1h", 180 to "+3h", 1440 to "Tomorrow").forEach { (mins, lbl) ->
                        FilterChip(
                            selected = delayMinutes == mins,
                            onClick = { delayMinutes = mins },
                            label = { Text(lbl) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Alarm, contentDescription = null, tint = JarvisGold, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Priority Alarm Mode", style = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary))
                    }
                    Switch(checked = isAlarm, onCheckedChange = { isAlarm = it })
                }
                Button(
                    onClick = {
                        onCreateReminder(
                            title,
                            note,
                            System.currentTimeMillis() + delayMinutes * 60_000L,
                            isAlarm
                        )
                        title = ""
                        note = ""
                    },
                    enabled = title.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_reminder_button")
                ) {
                    Text("Schedule Local Notification", fontWeight = FontWeight.Bold)
                }
            }
        }

        if (reminders.isEmpty()) {
            item {
                HudGlassCard {
                    Text(
                        text = "No scheduled reminders yet. Say \"Remind me to check emails in 15 minutes\" or add one above.",
                        style = MaterialTheme.typography.bodyMedium.copy(color = HudTextSecondary)
                    )
                }
            }
        } else {
            items(reminders, key = { it.id }) { rem ->
                HudGlassCard(accentGold = rem.isAlarm && !rem.isCompleted) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { onToggleReminder(rem) }) {
                            Icon(
                                imageVector = if (rem.isCompleted) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                contentDescription = "Toggle completion",
                                tint = if (rem.isCompleted) HudEmerald else ArcCyan
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rem.title,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    color = if (rem.isCompleted) HudTextMuted else HudTextPrimary,
                                    textDecoration = if (rem.isCompleted) TextDecoration.LineThrough else TextDecoration.None
                                )
                            )
                            Text(
                                text = "${if (rem.isAlarm) "ALARM • " else ""}${fmt.format(Date(rem.triggerAtMillis))}" +
                                    if (rem.note.isNotBlank()) " — ${rem.note}" else "",
                                style = MaterialTheme.typography.labelSmall.copy(color = JarvisGold)
                            )
                        }
                        IconButton(onClick = { onDeleteReminder(rem) }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = stringResource(R.string.cd_delete_item),
                                tint = HudCrimsonAlert
                            )
                        }
                    }
                }
            }
        }
    }
}
