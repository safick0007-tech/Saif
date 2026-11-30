package com.example.ui.components

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ScheduleSend
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.core.accessibility.AccessibilityShieldUiState
import com.example.core.scheduler.ScheduledPhotoJson
import com.example.core.scheduler.SharePlatformCatalog
import com.example.data.AssistantSettings
import com.example.data.ScheduledPhotoJobEntity
import com.example.data.ScheduledPhotoStatus
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudCrimsonAlert
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudObsidian
import com.example.ui.theme.HudPanelDark
import com.example.ui.theme.HudTextMuted
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright
import com.example.ui.theme.OrbitronFamily
import com.example.viewmodel.PhotoSchedulerUiState
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhotoSchedulerDialog(
    state: PhotoSchedulerUiState,
    jobs: List<ScheduledPhotoJobEntity>,
    settings: AssistantSettings,
    accessibilityState: AccessibilityShieldUiState,
    onScheduleJob: (
        photoUris: List<Uri>,
        targetPackages: List<String>,
        recipientName: String,
        caption: String,
        scheduledAtMillis: Long
    ) -> Unit,
    onRunJobNow: (Long) -> Unit,
    onCancelJob: (Long) -> Unit,
    onDeleteJob: (ScheduledPhotoJobEntity) -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isBangla = settings.languageMode != "EN"

    var selectedPhotoUris by remember(state.openedToken) { mutableStateOf<List<Uri>>(emptyList()) }
    var selectedPackages by remember(state.openedToken) {
        mutableStateOf(
            state.prefillPackages.ifEmpty { listOf(SharePlatformCatalog.PKG_WHATSAPP) }.toSet()
        )
    }
    var recipientName by remember(state.openedToken) { mutableStateOf(state.prefillRecipient) }
    var caption by remember(state.openedToken) { mutableStateOf(state.prefillCaption) }
    var scheduledAtMillis by remember(state.openedToken) {
        mutableLongStateOf(
            state.prefillTimeMillis ?: (System.currentTimeMillis() + 15 * 60_000L)
        )
    }
    var showOtherApps by remember { mutableStateOf(false) }

    // Zero-permission Android Photo Picker (up to 10 photos)
    val multiPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris ->
        if (uris.isNotEmpty()) {
            selectedPhotoUris = (selectedPhotoUris + uris).distinct().take(10)
        }
    }

    // System Contact Picker (zero extra runtime permission needed to pick a contact display name)
    val contactPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickContact()
    ) { contactUri ->
        if (contactUri != null) {
            runCatching {
                context.contentResolver.query(
                    contactUri,
                    arrayOf(ContactsContract.Contacts.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name = cursor.getString(0)?.trim().orEmpty()
                        if (name.isNotBlank()) recipientName = name
                    }
                }
            }
        }
    }

    fun openDatePicker() {
        val cal = Calendar.getInstance().apply { timeInMillis = scheduledAtMillis }
        DatePickerDialog(
            context,
            { _, year, month, day ->
                val updated = Calendar.getInstance().apply {
                    timeInMillis = scheduledAtMillis
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, month)
                    set(Calendar.DAY_OF_MONTH, day)
                }
                scheduledAtMillis = updated.timeInMillis
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    fun openTimePicker() {
        val cal = Calendar.getInstance().apply { timeInMillis = scheduledAtMillis }
        TimePickerDialog(
            context,
            { _, hourOfDay, minute ->
                val updated = Calendar.getInstance().apply {
                    timeInMillis = scheduledAtMillis
                    set(Calendar.HOUR_OF_DAY, hourOfDay)
                    set(Calendar.MINUTE, minute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                if (updated.timeInMillis <= System.currentTimeMillis() + 5_000L) {
                    updated.add(Calendar.DAY_OF_YEAR, 1)
                }
                scheduledAtMillis = updated.timeInMillis
            },
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE),
            false
        ).show()
    }

    val primaryPlatforms = remember(state.availablePlatforms) {
        state.availablePlatforms.filter { it.isPrimary }
    }
    val extraPlatforms = remember(state.availablePlatforms) {
        state.availablePlatforms.filter { !it.isPrimary }
    }

    val formattedTime = remember(scheduledAtMillis) {
        SimpleDateFormat("EEE, dd MMM • hh:mm a", Locale.getDefault()).format(Date(scheduledAtMillis))
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 760.dp)
                .testTag("photo_scheduler_dialog"),
            shape = RoundedCornerShape(20.dp),
            color = HudObsidian.copy(alpha = 0.98f),
            border = BorderStroke(1.2.dp, ArcCyan.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.ScheduleSend,
                            contentDescription = null,
                            tint = ArcCyanBright,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "SCHEDULE PHOTOS",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = OrbitronFamily,
                                    color = ArcCyanBright,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                            Text(
                                text = if (isBangla) {
                                    "মাল্টি-প্ল্যাটফর্ম অটো-সেন্ড • লক-স্ক্রিন ভয়েস অ্যালার্ট (${settings.userDisplayName})"
                                } else {
                                    "Multi-Platform Auto-Send • Lock-Screen Voice Alert (${settings.userDisplayName})"
                                },
                                style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("close_photo_scheduler_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Photo Scheduler",
                            tint = HudTextSecondary
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Exact Alarm Permission Alert if Android 12+ permission is not yet granted
                    if (!state.canScheduleExactAlarms) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = JarvisGold.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, JarvisGold),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Exact Alarm Permission Recommended",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            color = JarvisGoldBright,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                    Text(
                                        text = "Enable Alarms & Reminders so photos trigger at the exact scheduled minute.",
                                        style = MaterialTheme.typography.labelSmall.copy(color = HudTextPrimary)
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = onOpenExactAlarmSettings,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = JarvisGold,
                                        contentColor = HudDeepSpace
                                    ),
                                    modifier = Modifier.testTag("grant_exact_alarm_button")
                                ) {
                                    Text("Allow", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    // Step 1: Pick Photos (Zero-permission Photo Picker)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "1. SELECT PHOTOS (${selectedPhotoUris.size}/10)",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    color = ArcCyanBright,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                            OutlinedButton(
                                onClick = {
                                    multiPhotoPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                border = BorderStroke(1.dp, ArcCyan),
                                modifier = Modifier.testTag("pick_scheduled_photos_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AddPhotoAlternate,
                                    contentDescription = "Pick Photos",
                                    tint = ArcCyanBright,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (selectedPhotoUris.isEmpty()) "Pick Photos" else "Add More",
                                    color = ArcCyanBright
                                )
                            }
                        }

                        if (selectedPhotoUris.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                selectedPhotoUris.forEach { uri ->
                                    Box(
                                        modifier = Modifier
                                            .size(72.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .border(1.dp, ArcCyan.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                                    ) {
                                        AsyncImage(
                                            model = uri,
                                            contentDescription = "Selected scheduled photo",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(3.dp)
                                                .size(20.dp)
                                                .clip(CircleShape)
                                                .background(HudDeepSpace.copy(alpha = 0.85f))
                                                .clickable {
                                                    selectedPhotoUris = selectedPhotoUris - uri
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Remove photo",
                                                tint = HudCrimsonAlert,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = HudPanelDark,
                                border = BorderStroke(1.dp, HudBorderCyan),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        multiPhotoPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AddPhotoAlternate,
                                        contentDescription = null,
                                        tint = ArcCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (isBangla) {
                                            "গ্যালারি থেকে ১ বা একাধিক ছবি বাছাই করুন"
                                        } else {
                                            "Tap to pick 1 or more photos from gallery"
                                        },
                                        style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
                                    )
                                }
                            }
                        }
                    }

                    // Step 2: Target Platforms (Multi-Select)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "2. TARGET PLATFORMS (${selectedPackages.size} selected)",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = ArcCyanBright,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            primaryPlatforms.forEach { platform ->
                                val selected = platform.packageName in selectedPackages
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        selectedPackages = if (selected) {
                                            selectedPackages - platform.packageName
                                        } else {
                                            selectedPackages + platform.packageName
                                        }
                                    },
                                    leadingIcon = if (selected) {
                                        {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    } else null,
                                    label = {
                                        Text(
                                            text = if (platform.isInstalled) platform.displayName else "${platform.displayName}*",
                                            fontSize = 12.sp
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ArcCyan.copy(alpha = 0.25f),
                                        selectedLabelColor = ArcCyanBright,
                                        selectedLeadingIconColor = ArcCyanBright
                                    ),
                                    modifier = Modifier.testTag("platform_chip_${platform.shortTag.lowercase()}")
                                )
                            }
                        }

                        if (extraPlatforms.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showOtherApps = !showOtherApps }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Other Installed Share Apps (${extraPlatforms.size})",
                                    style = MaterialTheme.typography.labelSmall.copy(color = JarvisGoldBright)
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    imageVector = if (showOtherApps) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = "Toggle other apps",
                                    tint = JarvisGoldBright,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            if (showOtherApps) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    extraPlatforms.forEach { app ->
                                        val selected = app.packageName in selectedPackages
                                        FilterChip(
                                            selected = selected,
                                            onClick = {
                                                selectedPackages = if (selected) {
                                                    selectedPackages - app.packageName
                                                } else {
                                                    selectedPackages + app.packageName
                                                }
                                            },
                                            label = { Text(app.displayName, fontSize = 11.sp) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = JarvisGold.copy(alpha = 0.24f),
                                                selectedLabelColor = JarvisGoldBright
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Step 3: Recipient & Caption
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "3. RECIPIENT & CAPTION",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = ArcCyanBright,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = recipientName,
                                onValueChange = { recipientName = it },
                                label = { Text("Recipient Name (optional)") },
                                singleLine = true,
                                colors = schedulerTextFieldColors(),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("scheduled_recipient_input")
                            )
                            OutlinedButton(
                                onClick = { contactPicker.launch(null) },
                                border = BorderStroke(1.dp, JarvisGold),
                                modifier = Modifier.testTag("pick_scheduled_contact_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Contacts,
                                    contentDescription = "Pick from Contacts",
                                    tint = JarvisGoldBright,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        OutlinedTextField(
                            value = caption,
                            onValueChange = { caption = it },
                            label = { Text("Caption / Post Message (optional)") },
                            maxLines = 2,
                            colors = schedulerTextFieldColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("scheduled_caption_input")
                        )
                    }

                    // Step 4: Exact Date & Time
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "4. SCHEDULED DATE & TIME",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = ArcCyanBright,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = HudPanelDark,
                            border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Alarm,
                                        contentDescription = null,
                                        tint = JarvisGoldBright,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = formattedTime,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = HudTextPrimary,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    IconButton(
                                        onClick = { openDatePicker() },
                                        modifier = Modifier
                                            .size(34.dp)
                                            .testTag("pick_scheduled_date_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CalendarMonth,
                                            contentDescription = "Pick Date",
                                            tint = ArcCyanBright,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { openTimePicker() },
                                        modifier = Modifier
                                            .size(34.dp)
                                            .testTag("pick_scheduled_time_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AccessTime,
                                            contentDescription = "Pick Time",
                                            tint = JarvisGoldBright,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Quick time presets
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "+2 Min" to { System.currentTimeMillis() + 2 * 60_000L },
                                "+15 Min" to { System.currentTimeMillis() + 15 * 60_000L },
                                "+1 Hour" to { System.currentTimeMillis() + 60 * 60_000L },
                                "4:00 PM" to {
                                    Calendar.getInstance().apply {
                                        set(Calendar.HOUR_OF_DAY, 16)
                                        set(Calendar.MINUTE, 0)
                                        set(Calendar.SECOND, 0)
                                        if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
                                    }.timeInMillis
                                },
                                "9:00 AM" to {
                                    Calendar.getInstance().apply {
                                        set(Calendar.HOUR_OF_DAY, 9)
                                        set(Calendar.MINUTE, 0)
                                        set(Calendar.SECOND, 0)
                                        if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
                                    }.timeInMillis
                                }
                            ).forEach { (label, compute) ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = HudDeepSpace,
                                    border = BorderStroke(1.dp, HudBorderCyan),
                                    modifier = Modifier.clickable { scheduledAtMillis = compute() }
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Accessibility auto-click notice if Accessibility Service is OFF
                    if (!accessibilityState.isOperational) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = HudPanelDark,
                            border = BorderStroke(1.dp, HudBorderCyan),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Accessibility is OFF: JARVIS will open each app with photos & caption ready, then prompt you to tap Send.",
                                    style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary),
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "ENABLE",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = ArcCyanBright,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    modifier = Modifier
                                        .clickable { onOpenAccessibilitySettings() }
                                        .padding(4.dp)
                                )
                            }
                        }
                    }

                    // Primary Schedule CTA
                    Button(
                        onClick = {
                            onScheduleJob(
                                selectedPhotoUris,
                                selectedPackages.toList(),
                                recipientName.trim(),
                                caption.trim(),
                                scheduledAtMillis
                            )
                            selectedPhotoUris = emptyList()
                            caption = ""
                        },
                        enabled = selectedPhotoUris.isNotEmpty() && selectedPackages.isNotEmpty() && !state.isSavingJob,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ArcCyan,
                            contentColor = HudDeepSpace
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .testTag("confirm_schedule_photo_button")
                    ) {
                        if (state.isSavingJob) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = HudDeepSpace
                            )
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (isBangla) "শিডিউল কনফার্ম করুন" else "Schedule Photo Delivery",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // Active Scheduled Queue List
                    if (jobs.isNotEmpty()) {
                        HorizontalDivider(color = HudBorderCyan.copy(alpha = 0.45f))
                        Text(
                            text = "SCHEDULED PHOTO QUEUE (${jobs.size})",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = JarvisGoldBright,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            jobs.forEach { job ->
                                ScheduledPhotoJobRow(
                                    job = job,
                                    onRunNow = { onRunJobNow(job.id) },
                                    onCancel = { onCancelJob(job.id) },
                                    onDelete = { onDeleteJob(job) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScheduledPhotoJobRow(
    job: ScheduledPhotoJobEntity,
    onRunNow: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val status = runCatching { ScheduledPhotoStatus.valueOf(job.status) }
        .getOrDefault(ScheduledPhotoStatus.PENDING)
    val photoPaths = remember(job.photoPathsJson) { ScheduledPhotoJson.decodeStringList(job.photoPathsJson) }
    val platformNames = remember(job.targetPackagesJson) {
        ScheduledPhotoJson.decodeStringList(job.targetPackagesJson).map {
            SharePlatformCatalog.displayNameForPackage(context, it)
        }
    }
    val timeText = remember(job.scheduledAtMillis) {
        SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(job.scheduledAtMillis))
    }

    val statusColor = when (status) {
        ScheduledPhotoStatus.PENDING -> ArcCyanBright
        ScheduledPhotoStatus.WAITING_FOR_UNLOCK -> JarvisGoldBright
        ScheduledPhotoStatus.SENDING -> HudEmerald
        ScheduledPhotoStatus.COMPLETED -> HudEmerald
        ScheduledPhotoStatus.FAILED, ScheduledPhotoStatus.CANCELLED -> HudCrimsonAlert
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = HudPanelDark,
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val firstFile = photoPaths.firstOrNull()?.let { File(it) }?.takeIf { it.exists() }
            if (firstFile != null) {
                AsyncImage(
                    model = firstFile,
                    contentDescription = "Scheduled job thumbnail",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, HudBorderCyan, RoundedCornerShape(8.dp))
                )
                Spacer(Modifier.width(10.dp))
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${photoPaths.size} photo(s) • $timeText",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = HudTextPrimary,
                            fontWeight = FontWeight.SemiBold
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = statusColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = status.label.uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = statusColor,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = platformNames.joinToString(" • ").ifBlank { "Target Apps" } +
                        if (job.recipientName.isNotBlank()) " → ${job.recipientName}" else "",
                    style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (job.lastStatusNote.isNotBlank()) {
                    Text(
                        text = job.lastStatusNote,
                        style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (status == ScheduledPhotoStatus.PENDING || status == ScheduledPhotoStatus.WAITING_FOR_UNLOCK) {
                    IconButton(onClick = onRunNow, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Send Now",
                            tint = HudEmerald,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onCancel, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Default.Cancel,
                            contentDescription = "Cancel Schedule",
                            tint = JarvisGoldBright,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete Job",
                        tint = HudCrimsonAlert,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun ScheduledPhotoSettingsCard(
    settings: AssistantSettings,
    canScheduleExactAlarms: Boolean,
    pendingJobsCount: Int,
    accessibilityState: AccessibilityShieldUiState,
    onUpdateSettings: ((AssistantSettings) -> AssistantSettings) -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenPhotoScheduler: () -> Unit
) {
    var displayNameInput by remember(settings.userDisplayName) {
        mutableStateOf(settings.userDisplayName)
    }

    HudGlassCard(accentGold = true) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.ScheduleSend,
                    contentDescription = null,
                    tint = JarvisGoldBright,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "SCHEDULED PHOTO SENDER & ALERTS",
                    style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright)
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (canScheduleExactAlarms) HudEmerald.copy(alpha = 0.2f) else JarvisGold.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, if (canScheduleExactAlarms) HudEmerald else JarvisGold)
            ) {
                Text(
                    text = if (canScheduleExactAlarms) "EXACT ALARM OK" else "NEEDS ALARM PERM",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = if (canScheduleExactAlarms) HudEmerald else JarvisGoldBright,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "Schedules multi-platform photo sends (WhatsApp, Telegram, Instagram, Facebook, Messenger) with a lock-screen voice alert calling you by name and auto-execution on unlock.",
            style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
        )

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = displayNameInput,
                onValueChange = { displayNameInput = it },
                label = { Text("Your Display Name (Voice Alert)") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        tint = ArcCyan,
                        modifier = Modifier.size(18.dp)
                    )
                },
                singleLine = true,
                colors = schedulerTextFieldColors(),
                modifier = Modifier
                    .weight(1f)
                    .testTag("user_display_name_input")
            )
            Button(
                onClick = {
                    onUpdateSettings {
                        it.copy(userDisplayName = displayNameInput.trim().ifBlank { "সফিক" })
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                modifier = Modifier.testTag("save_user_display_name_button")
            ) {
                Text("Save", fontWeight = FontWeight.Bold)
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Override Silent Mode for Scheduled Alerts",
                    style = MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary)
                )
                Text(
                    text = "Routes lock-screen voice unlock alert via Alarm audio stream",
                    style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary)
                )
            }
            Switch(
                checked = settings.overrideSilentForScheduledAlerts,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(overrideSilentForScheduledAlerts = enabled) }
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = HudDeepSpace,
                    checkedTrackColor = JarvisGold
                ),
                modifier = Modifier.testTag("override_silent_scheduled_alerts_switch")
            )
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onOpenPhotoScheduler,
                colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                modifier = Modifier
                    .weight(1f)
                    .testTag("control_open_photo_scheduler_button")
            ) {
                Icon(Icons.Default.ScheduleSend, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (pendingJobsCount > 0) "Schedule ($pendingJobsCount)" else "Schedule Photos",
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
            if (!canScheduleExactAlarms) {
                OutlinedButton(
                    onClick = onOpenExactAlarmSettings,
                    border = BorderStroke(1.dp, JarvisGold),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.OpenInNew, contentDescription = null, tint = JarvisGoldBright, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Exact Alarm", color = JarvisGoldBright, maxLines = 1)
                }
            } else if (!accessibilityState.isOperational) {
                OutlinedButton(
                    onClick = onOpenAccessibilitySettings,
                    border = BorderStroke(1.dp, JarvisGold),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.OpenInNew, contentDescription = null, tint = JarvisGoldBright, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Auto-Send", color = JarvisGoldBright, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun schedulerTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ArcCyan,
    unfocusedBorderColor = HudBorderCyan,
    focusedTextColor = HudTextPrimary,
    unfocusedTextColor = HudTextPrimary,
    focusedLabelColor = ArcCyanBright,
    unfocusedLabelColor = HudTextMuted,
    cursorColor = ArcCyanBright
)
