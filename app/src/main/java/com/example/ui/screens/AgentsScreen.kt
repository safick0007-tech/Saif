package com.example.ui.screens

import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.VolumeUp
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.MemoryCategory
import com.example.ui.components.CitationChipRow
import com.example.ui.components.HudGlassCard
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudBorderGold
import com.example.ui.theme.HudCrimsonAlert
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudPanelDark
import com.example.ui.theme.HudTextMuted
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.OrbitronFamily
import com.example.viewmodel.AgentSubTab
import com.example.viewmodel.AgentWorkState
import com.example.viewmodel.VisionWorkUiState

@Composable
fun AgentsScreen(
    selectedSubTab: AgentSubTab,
    onSelectSubTab: (AgentSubTab) -> Unit,
    researchState: AgentWorkState,
    devState: AgentWorkState,
    visionState: VisionWorkUiState,
    onRunResearch: (String) -> Unit,
    onRunDevAgent: (taskType: String, language: String, prompt: String) -> Unit,
    onPickImageUri: (Uri) -> Unit,
    onCaptureBitmap: (Bitmap) -> Unit,
    onPickDocumentUri: (Uri) -> Unit,
    onAnalyzeAttachment: (String) -> Unit,
    onClearAttachment: () -> Unit,
    onSpeakText: (String) -> Unit,
    onSaveToMemory: (MemoryCategory, String, String) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 680.dp)
            .padding(horizontal = 14.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = "AI AGENTS & MULTIMODAL LAB",
            style = MaterialTheme.typography.headlineMedium.copy(
                fontFamily = OrbitronFamily,
                color = ArcCyan
            )
        )
        Text(
            text = "Deep Research • Dev & Code Helper • Vision & File Processor",
            style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
        )
        Spacer(Modifier.height(10.dp))

        // Mode Switcher Pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AgentSubTab.entries.forEach { tab ->
                val selected = tab == selectedSubTab
                FilterChip(
                    selected = selected,
                    onClick = { onSelectSubTab(tab) },
                    label = {
                        Text(
                            text = tab.title,
                            style = MaterialTheme.typography.labelLarge
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = when (tab) {
                                AgentSubTab.RESEARCH -> Icons.Default.Science
                                AgentSubTab.DEV -> Icons.Default.Code
                                AgentSubTab.VISION -> Icons.Default.Psychology
                            },
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ArcCyan.copy(alpha = 0.22f),
                        selectedLabelColor = ArcCyanBright,
                        selectedLeadingIconColor = JarvisGoldBright,
                        containerColor = HudPanelDark,
                        labelColor = HudTextSecondary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = selected,
                        borderColor = HudBorderCyan,
                        selectedBorderColor = ArcCyan
                    ),
                    modifier = Modifier.testTag("agent_tab_${tab.name.lowercase()}")
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        when (selectedSubTab) {
            AgentSubTab.RESEARCH -> ResearchAgentPanel(
                state = researchState,
                onRunResearch = onRunResearch,
                onSpeakText = onSpeakText,
                onSaveToMemory = onSaveToMemory,
                onOpenUrl = onOpenUrl
            )
            AgentSubTab.DEV -> DevAgentPanel(
                state = devState,
                onRunDevAgent = onRunDevAgent,
                onSpeakText = onSpeakText
            )
            AgentSubTab.VISION -> VisionProcessorPanel(
                visionState = visionState,
                onPickImageUri = onPickImageUri,
                onCaptureBitmap = onCaptureBitmap,
                onPickDocumentUri = onPickDocumentUri,
                onAnalyzeAttachment = onAnalyzeAttachment,
                onClearAttachment = onClearAttachment,
                onSpeakText = onSpeakText
            )
        }
    }
}

@Composable
private fun ResearchAgentPanel(
    state: AgentWorkState,
    onRunResearch: (String) -> Unit,
    onSpeakText: (String) -> Unit,
    onSaveToMemory: (MemoryCategory, String, String) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var topic by rememberSaveable { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            HudGlassCard {
                Text(
                    text = "DEEP RESEARCH AGENT (core/tasks/research)",
                    style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright)
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = topic,
                    onValueChange = { topic = it },
                    label = { Text("Research Topic (Bangla or English)") },
                    placeholder = { Text("e.g., Solid-state EV batteries 2026 breakthroughs") },
                    minLines = 2,
                    colors = hudTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("research_topic_input")
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "2026 AI Chips Comparison",
                        "বাংলাদেশে নবায়নযোগ্য জ্বালানির ভবিষ্যৎ",
                        "SpaceX Starship Latest Updates"
                    ).forEach { sample ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = HudDeepSpace,
                            border = BorderStroke(1.dp, HudBorderCyan),
                            modifier = Modifier.clickable { topic = sample }
                        ) {
                            Text(
                                text = sample,
                                style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { onRunResearch(topic) },
                    enabled = topic.isNotBlank() && state !is AgentWorkState.Running,
                    colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("run_research_button")
                ) {
                    Icon(Icons.Default.Science, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Launch Multi-Step Grounded Research", fontWeight = FontWeight.Bold)
                }
            }
        }

        item {
            AgentResultSection(
                state = state,
                emptyTip = "Enter any topic to launch a 3-stage Google Search grounded Markdown intelligence report with verified citations.",
                onSpeakText = onSpeakText,
                onCopy = { clipboard.setText(AnnotatedString(it)) },
                onSaveMemory = { text ->
                    onSaveToMemory(
                        MemoryCategory.CONTEXT,
                        "Research: ${topic.take(36)}",
                        text.take(450)
                    )
                },
                onOpenUrl = onOpenUrl
            )
        }
    }
}

@Composable
private fun DevAgentPanel(
    state: AgentWorkState,
    onRunDevAgent: (String, String, String) -> Unit,
    onSpeakText: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var taskType by rememberSaveable { mutableStateOf("Generate") }
    var language by rememberSaveable { mutableStateOf("Kotlin") }
    var prompt by rememberSaveable { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            HudGlassCard(accentGold = true) {
                Text(
                    text = "DEV & CODE HELPER AGENT (actions/dev_agent)",
                    style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright)
                )
                Spacer(Modifier.height(8.dp))

                // Task mode chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("Generate", "Debug", "Explain", "Optimize").forEach { mode ->
                        FilterChip(
                            selected = taskType == mode,
                            onClick = { taskType = mode },
                            label = { Text(mode) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = JarvisGold.copy(alpha = 0.28f),
                                selectedLabelColor = JarvisGoldBright
                            )
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                // Language chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("Kotlin", "Python", "TypeScript", "Java", "SQL", "C++").forEach { lang ->
                        FilterChip(
                            selected = language == lang,
                            onClick = { language = lang },
                            label = { Text(lang) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = ArcCyan.copy(alpha = 0.22f),
                                selectedLabelColor = ArcCyanBright
                            )
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("Describe task or paste code to $taskType") },
                    placeholder = { Text("e.g., Write a coroutine-safe token bucket rate limiter in Kotlin") },
                    minLines = 3,
                    colors = hudTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dev_prompt_input")
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { onRunDevAgent(taskType, language, prompt) },
                    enabled = prompt.isNotBlank() && state !is AgentWorkState.Running,
                    colors = ButtonDefaults.buttonColors(containerColor = JarvisGold, contentColor = HudDeepSpace),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("run_dev_agent_button")
                ) {
                    Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Execute $taskType ($language)", fontWeight = FontWeight.Bold)
                }
            }
        }

        item {
            AgentResultSection(
                state = state,
                emptyTip = "Select Generate, Debug, Explain, or Optimize to receive production code, syntax blocks, and quick static checks.",
                isMonospaceFriendly = true,
                onSpeakText = onSpeakText,
                onCopy = { clipboard.setText(AnnotatedString(it)) },
                onSaveMemory = null,
                onOpenUrl = {}
            )
        }
    }
}

@Composable
private fun VisionProcessorPanel(
    visionState: VisionWorkUiState,
    onPickImageUri: (Uri) -> Unit,
    onCaptureBitmap: (Bitmap) -> Unit,
    onPickDocumentUri: (Uri) -> Unit,
    onAnalyzeAttachment: (String) -> Unit,
    onClearAttachment: () -> Unit,
    onSpeakText: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var visionPrompt by rememberSaveable {
        mutableStateOf("Analyze this image/document, extract key information, and provide a concise summary.")
    }

    // Zero-permission Android Photo Picker (Google Play compliant)
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onPickImageUri(uri)
    }

    // Camera quick capture preview
    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bitmap ->
        if (bitmap != null) onCaptureBitmap(bitmap)
    }

    // Storage Access Framework document picker (PDF, TXT, MD, JSON, CSV, Code)
    val docPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onPickDocumentUri(uri)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            HudGlassCard {
                Text(
                    text = "VISION & FILE PROCESSOR (screen_processor / file_processor)",
                    style = MaterialTheme.typography.labelLarge.copy(color = ArcCyanBright)
                )
                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        border = BorderStroke(1.dp, ArcCyan),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pick_image_button")
                    ) {
                        Icon(Icons.Default.Image, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Image", color = ArcCyanBright, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { cameraLauncher.launch(null) },
                        border = BorderStroke(1.dp, JarvisGold),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("capture_camera_button")
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, tint = JarvisGold, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Camera", color = JarvisGoldBright, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = {
                            docPicker.launch(arrayOf("application/pdf", "text/*", "application/json"))
                        },
                        border = BorderStroke(1.dp, ArcCyan),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pick_document_button")
                    ) {
                        Icon(Icons.Default.Description, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("PDF/Doc", color = ArcCyanBright, style = MaterialTheme.typography.labelMedium)
                    }
                }

                // Loaded Attachment Preview
                val attachment = visionState.attachment
                if (attachment != null) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = HudDeepSpace,
                        border = BorderStroke(1.dp, HudBorderGold),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${attachment.displayName} (${attachment.mimeType})",
                                    style = MaterialTheme.typography.labelMedium.copy(color = JarvisGoldBright),
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = onClearAttachment, modifier = Modifier.size(30.dp)) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = stringResource(R.string.cd_delete_item),
                                        tint = HudCrimsonAlert,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            if (attachment.bitmaps.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Image(
                                    bitmap = attachment.bitmaps.first().asImageBitmap(),
                                    contentDescription = attachment.displayName,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(180.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(HudPanelDark)
                                )
                                if (attachment.bitmaps.size > 1) {
                                    Text(
                                        text = "+${attachment.bitmaps.size - 1} more rendered PDF page(s) queued for Gemini Vision",
                                        style = MaterialTheme.typography.labelSmall.copy(color = ArcCyan),
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }
                            } else if (!attachment.extractedText.isNullOrBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = attachment.extractedText.take(260) + "...",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        color = HudTextSecondary
                                    )
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = visionPrompt,
                    onValueChange = { visionPrompt = it },
                    label = { Text("Analysis Instruction") },
                    minLines = 2,
                    colors = hudTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vision_prompt_input")
                )

                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "Summarize key points",
                        "Extract all text (OCR)",
                        "বাংলায় সম্পূর্ণ ব্যাখ্যা দাও",
                        "Extract structured data table"
                    ).forEach { preset ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = HudDeepSpace,
                            border = BorderStroke(1.dp, HudBorderCyan),
                            modifier = Modifier.clickable { visionPrompt = preset }
                        ) {
                            Text(
                                text = preset,
                                style = MaterialTheme.typography.labelSmall.copy(color = ArcCyanBright),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { onAnalyzeAttachment(visionPrompt) },
                    enabled = visionState.attachment != null && visionState.workState !is AgentWorkState.Running,
                    colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("analyze_vision_button")
                ) {
                    Icon(Icons.Default.Psychology, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Run Gemini Vision / Document Scan", fontWeight = FontWeight.Bold)
                }
            }
        }

        item {
            AgentResultSection(
                state = visionState.workState,
                emptyTip = "Pick a screenshot/photo, capture with camera, or upload a PDF/TXT/JSON/code file for instant Gemini multimodal intelligence.",
                onSpeakText = onSpeakText,
                onCopy = { clipboard.setText(AnnotatedString(it)) },
                onSaveMemory = null,
                onOpenUrl = {}
            )
        }
    }
}

@Composable
private fun AgentResultSection(
    state: AgentWorkState,
    emptyTip: String,
    isMonospaceFriendly: Boolean = false,
    onSpeakText: (String) -> Unit,
    onCopy: (String) -> Unit,
    onSaveMemory: ((String) -> Unit)?,
    onOpenUrl: (String) -> Unit
) {
    when (state) {
        is AgentWorkState.Idle -> {
            HudGlassCard {
                Text(
                    text = emptyTip,
                    style = MaterialTheme.typography.bodyMedium.copy(color = HudTextSecondary)
                )
            }
        }
        is AgentWorkState.Running -> {
            HudGlassCard(accentGold = true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = JarvisGold
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = state.stageLabel,
                        style = MaterialTheme.typography.bodyMedium.copy(color = JarvisGoldBright)
                    )
                }
            }
        }
        is AgentWorkState.Error -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = HudCrimsonAlert.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, HudCrimsonAlert),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "AGENT ERROR: ${state.message}",
                    style = MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary),
                    modifier = Modifier.padding(14.dp)
                )
            }
        }
        is AgentWorkState.Success -> {
            HudGlassCard(accentGold = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "INTELLIGENCE OUTPUT",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = OrbitronFamily,
                            color = JarvisGoldBright
                        )
                    )
                    Row {
                        IconButton(onClick = { onSpeakText(state.content) }, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Default.VolumeUp,
                                contentDescription = stringResource(R.string.cd_speak_response),
                                tint = ArcCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(onClick = { onCopy(state.content) }, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = stringResource(R.string.cd_copy_text),
                                tint = JarvisGold,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (onSaveMemory != null) {
                            IconButton(onClick = { onSaveMemory(state.content) }, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    Icons.Default.BookmarkAdd,
                                    contentDescription = "Save to Memory Vault",
                                    tint = ArcCyanBright,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = state.content,
                    style = if (isMonospaceFriendly) {
                        MaterialTheme.typography.bodySmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            color = HudTextPrimary
                        )
                    } else {
                        MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary)
                    }
                )
                if (state.citations.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "VERIFIED SOURCES",
                        style = MaterialTheme.typography.labelSmall.copy(color = JarvisGold)
                    )
                    Spacer(Modifier.height(6.dp))
                    CitationChipRow(state.citations, onOpenUrl)
                }
            }
        }
    }
}

@Composable
internal fun hudTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ArcCyan,
    unfocusedBorderColor = HudBorderCyan,
    focusedLabelColor = ArcCyanBright,
    unfocusedLabelColor = HudTextSecondary,
    focusedTextColor = HudTextPrimary,
    unfocusedTextColor = HudTextPrimary,
    focusedContainerColor = HudDeepSpace.copy(alpha = 0.7f),
    unfocusedContainerColor = HudDeepSpace.copy(alpha = 0.55f),
    cursorColor = JarvisGold
)
