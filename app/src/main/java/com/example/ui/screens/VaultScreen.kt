package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ActionLogEntity
import com.example.data.MemoryCategory
import com.example.data.MemoryEntryEntity
import com.example.data.PluginActionType
import com.example.data.PluginCommandEntity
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
import com.example.ui.theme.JarvisGoldBright
import com.example.ui.theme.OrbitronFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class VaultSubSection(val label: String) {
    MEMORY("Memory Vault"),
    PLUGINS("Plugins"),
    UNDO("Action & Undo Log")
}

@Composable
fun VaultScreen(
    memories: List<MemoryEntryEntity>,
    plugins: List<PluginCommandEntity>,
    logs: List<ActionLogEntity>,
    onAddMemory: (MemoryCategory, String, String) -> Unit,
    onUpdateMemory: (MemoryEntryEntity) -> Unit,
    onDeleteMemory: (MemoryEntryEntity) -> Unit,
    onClearAllMemories: () -> Unit,
    onSavePlugin: (String, String, PluginActionType, String) -> Unit,
    onTogglePlugin: (PluginCommandEntity) -> Unit,
    onDeletePlugin: (PluginCommandEntity) -> Unit,
    onTestPluginCommand: (String) -> Unit,
    onUndoAction: (ActionLogEntity) -> Unit
) {
    var selectedSection by rememberSaveable { mutableStateOf(VaultSubSection.MEMORY) }
    var editingMemory by remember { mutableStateOf<MemoryEntryEntity?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 680.dp)
            .padding(horizontal = 14.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = "MEMORY VAULT & PLUGINS",
            style = MaterialTheme.typography.headlineMedium.copy(
                fontFamily = OrbitronFamily,
                color = ArcCyan
            )
        )
        Text(
            text = "Persistent Room Memory • Custom Commands • Reversible Undo History",
            style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
        )
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VaultSubSection.entries.forEach { sec ->
                val isSelected = sec == selectedSection
                FilterChip(
                    selected = isSelected,
                    onClick = { selectedSection = sec },
                    label = { Text(sec.label, style = MaterialTheme.typography.labelLarge) },
                    leadingIcon = {
                        Icon(
                            imageVector = when (sec) {
                                VaultSubSection.MEMORY -> Icons.Default.Memory
                                VaultSubSection.PLUGINS -> Icons.Default.Extension
                                VaultSubSection.UNDO -> Icons.Default.History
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
                        selected = isSelected,
                        borderColor = HudBorderCyan,
                        selectedBorderColor = ArcCyan
                    ),
                    modifier = Modifier.testTag("vault_section_${sec.name.lowercase()}")
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        when (selectedSection) {
            VaultSubSection.MEMORY -> MemoryVaultSection(
                memories = memories,
                onAddMemory = onAddMemory,
                onEditMemory = { editingMemory = it },
                onDeleteMemory = onDeleteMemory,
                onClearAllMemories = onClearAllMemories
            )
            VaultSubSection.PLUGINS -> PluginsSection(
                plugins = plugins,
                onSavePlugin = onSavePlugin,
                onTogglePlugin = onTogglePlugin,
                onDeletePlugin = onDeletePlugin,
                onTestPluginCommand = onTestPluginCommand
            )
            VaultSubSection.UNDO -> UndoLogSection(
                logs = logs,
                onUndoAction = onUndoAction
            )
        }
    }

    editingMemory?.let { mem ->
        EditMemoryDialog(
            entry = mem,
            onDismiss = { editingMemory = null },
            onSave = { updated ->
                onUpdateMemory(updated)
                editingMemory = null
            }
        )
    }
}

@Composable
private fun MemoryVaultSection(
    memories: List<MemoryEntryEntity>,
    onAddMemory: (MemoryCategory, String, String) -> Unit,
    onEditMemory: (MemoryEntryEntity) -> Unit,
    onDeleteMemory: (MemoryEntryEntity) -> Unit,
    onClearAllMemories: () -> Unit
) {
    var category by remember { mutableStateOf(MemoryCategory.PREFERENCE) }
    var keyText by rememberSaveable { mutableStateOf("") }
    var valueText by rememberSaveable { mutableStateOf("") }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    val filtered = remember(memories, searchQuery) {
        if (searchQuery.isBlank()) memories
        else memories.filter {
            it.memoryKey.contains(searchQuery, true) ||
                it.memoryValue.contains(searchQuery, true) ||
                it.category.contains(searchQuery, true)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            HudGlassCard(accentGold = true) {
                Text(
                    text = "STORE LONG-TERM MEMORY (memory_manager)",
                    style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright)
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MemoryCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.label) }
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = keyText,
                    onValueChange = { keyText = it },
                    label = { Text("Memory Key (e.g., Favorite Language)") },
                    singleLine = true,
                    colors = hudTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("memory_key_input")
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = valueText,
                    onValueChange = { valueText = it },
                    label = { Text("Fact / Preference Detail") },
                    minLines = 2,
                    colors = hudTextFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("memory_value_input")
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onAddMemory(category, keyText, valueText)
                            keyText = ""
                            valueText = ""
                        },
                        enabled = keyText.isNotBlank() && valueText.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("save_memory_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Commit to Vault", fontWeight = FontWeight.Bold)
                    }
                    if (memories.isNotEmpty()) {
                        OutlinedButton(
                            onClick = onClearAllMemories,
                            border = BorderStroke(1.dp, HudCrimsonAlert)
                        ) {
                            Text("Clear All", color = HudCrimsonAlert)
                        }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search stored memories...") },
                singleLine = true,
                colors = hudTextFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (filtered.isEmpty()) {
            item {
                HudGlassCard {
                    Text(
                        text = "Memory Vault is empty. Say \"Remember that my project deadline is Friday\" or \"মনে রাখো আমার শহর বনগাঁ\" to store context automatically.",
                        style = MaterialTheme.typography.bodyMedium.copy(color = HudTextSecondary)
                    )
                }
            }
        } else {
            items(filtered, key = { it.id }) { mem ->
                HudGlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "[${mem.category}] ${mem.memoryKey}",
                                style = MaterialTheme.typography.titleSmall.copy(color = ArcCyanBright)
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = mem.memoryValue,
                                style = MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary)
                            )
                            Text(
                                text = "Source: ${mem.source}",
                                style = MaterialTheme.typography.labelSmall.copy(color = HudTextMuted)
                            )
                        }
                        Row {
                            IconButton(onClick = { onEditMemory(mem) }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit memory", tint = JarvisGold)
                            }
                            IconButton(onClick = { onDeleteMemory(mem) }) {
                                Icon(
                                    Icons.Default.Delete,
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
}

@Composable
private fun EditMemoryDialog(
    entry: MemoryEntryEntity,
    onDismiss: () -> Unit,
    onSave: (MemoryEntryEntity) -> Unit
) {
    var keyText by remember { mutableStateOf(entry.memoryKey) }
    var valueText by remember { mutableStateOf(entry.memoryValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HudPanelDark,
        title = { Text("Edit Memory Entry", color = JarvisGoldBright) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = keyText,
                    onValueChange = { keyText = it },
                    label = { Text("Key") },
                    colors = hudTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = valueText,
                    onValueChange = { valueText = it },
                    label = { Text("Value") },
                    minLines = 2,
                    colors = hudTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(entry.copy(memoryKey = keyText.trim(), memoryValue = valueText.trim())) },
                enabled = keyText.isNotBlank() && valueText.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = ArcCyan, contentColor = HudDeepSpace)
            ) {
                Text("Save", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("Cancel", color = HudTextSecondary) }
        }
    )
}

@Composable
private fun PluginsSection(
    plugins: List<PluginCommandEntity>,
    onSavePlugin: (String, String, PluginActionType, String) -> Unit,
    onTogglePlugin: (PluginCommandEntity) -> Unit,
    onDeletePlugin: (PluginCommandEntity) -> Unit,
    onTestPluginCommand: (String) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }
    var trigger by rememberSaveable { mutableStateOf("") }
    var actionType by remember { mutableStateOf(PluginActionType.AI_PROMPT) }
    var payload by rememberSaveable { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            HudGlassCard(accentGold = true) {
                Text(
                    text = "COMMAND & PLUGIN MANAGER (core/plugin_loader)",
                    style = MaterialTheme.typography.labelLarge.copy(color = JarvisGoldBright)
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Plugin Command Name") },
                    singleLine = true,
                    colors = hudTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = trigger,
                    onValueChange = { trigger = it },
                    label = { Text("Trigger Phrase (Voice / Text)") },
                    placeholder = { Text("e.g., code review") },
                    singleLine = true,
                    colors = hudTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PluginActionType.entries.forEach { t ->
                        FilterChip(
                            selected = actionType == t,
                            onClick = { actionType = t },
                            label = { Text(t.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = payload,
                    onValueChange = { payload = it },
                    label = { Text("Action Payload (AI prompt / app name / search query)") },
                    minLines = 2,
                    colors = hudTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        onSavePlugin(name, trigger, actionType, payload)
                        name = ""
                        trigger = ""
                        payload = ""
                    },
                    enabled = name.isNotBlank() && trigger.isNotBlank() && payload.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = JarvisGold, contentColor = HudDeepSpace),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("register_plugin_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Register Local Plugin", fontWeight = FontWeight.Bold)
                }
            }
        }

        items(plugins, key = { it.id }) { plugin ->
            HudGlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(plugin.name, style = MaterialTheme.typography.titleMedium.copy(color = HudTextPrimary))
                        Text(
                            text = "Trigger: \"${plugin.triggerPhrase}\" • ${plugin.actionType}",
                            style = MaterialTheme.typography.labelSmall.copy(color = ArcCyan)
                        )
                    }
                    Switch(
                        checked = plugin.isEnabled,
                        onCheckedChange = { onTogglePlugin(plugin) },
                        colors = SwitchDefaults.colors(checkedThumbColor = HudDeepSpace, checkedTrackColor = ArcCyan)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(plugin.payload, style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary))
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onTestPluginCommand(plugin.triggerPhrase) },
                        border = BorderStroke(1.dp, ArcCyan),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Trigger Now", color = ArcCyanBright)
                    }
                    IconButton(onClick = { onDeletePlugin(plugin) }) {
                        Icon(
                            Icons.Default.Delete,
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
private fun UndoLogSection(
    logs: List<ActionLogEntity>,
    onUndoAction: (ActionLogEntity) -> Unit
) {
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss • MMM d", Locale.US) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (logs.isEmpty()) {
            item {
                HudGlassCard {
                    Text(
                        text = "No tactical action history recorded yet. All Mark-LVII operations and reversible Undo checkpoints appear here.",
                        style = MaterialTheme.typography.bodyMedium.copy(color = HudTextSecondary)
                    )
                }
            }
        } else {
            items(logs, key = { it.id }) { log ->
                HudGlassCard(accentGold = log.canUndo && !log.isUndone, contentPadding = 10.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = log.moduleName,
                                style = MaterialTheme.typography.labelSmall.copy(color = ArcCyan)
                            )
                            Text(
                                text = log.description,
                                style = MaterialTheme.typography.bodyMedium.copy(color = HudTextPrimary)
                            )
                            Text(
                                text = timeFmt.format(Date(log.timestamp)) + if (log.isUndone) " • UNDONE" else "",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (log.isUndone) HudEmerald else HudTextMuted
                                )
                            )
                        }
                        if (log.canUndo && !log.isUndone) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = JarvisGold.copy(alpha = 0.22f),
                                border = BorderStroke(1.dp, JarvisGold)
                            ) {
                                IconButton(
                                    onClick = { onUndoAction(log) },
                                    modifier = Modifier.testTag("undo_action_${log.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Undo,
                                        contentDescription = stringResource(R.string.cd_undo_action),
                                        tint = JarvisGoldBright
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
