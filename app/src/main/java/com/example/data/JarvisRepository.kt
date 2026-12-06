package com.example.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

class JarvisRepository(
    private val db: JarvisDatabase,
    private val preferences: JarvisPreferences
) {
    val messages: Flow<List<ChatMessageEntity>> = db.chatDao().observeMessages()
    val memories: Flow<List<MemoryEntryEntity>> = db.memoryDao().observeMemories()
    val reminders: Flow<List<ReminderEntity>> = db.reminderDao().observeReminders()
    val routines: Flow<List<RoutineEntity>> = db.routineDao().observeRoutines()
    val plugins: Flow<List<PluginCommandEntity>> = db.pluginDao().observePlugins()
    val actionLogs: Flow<List<ActionLogEntity>> = db.actionLogDao().observeLogs()
    val scheduledPhotoJobs: Flow<List<ScheduledPhotoJobEntity>> = db.scheduledPhotoDao().observeJobs()
    val ytViralMessages: Flow<List<YouTubeViralMessageEntity>> = db.youTubeStudioDao().observeViralMessages()
    val ytUnreadViralCount: Flow<Int> = db.youTubeStudioDao().observeUnreadViralCount()
    val ytScheduledUploads: Flow<List<YouTubeScheduledUploadEntity>> = db.youTubeStudioDao().observeScheduledUploads()
    val settings: Flow<AssistantSettings> = preferences.settingsFlow

    suspend fun ensureStarterData() {
        if (db.routineDao().count() == 0) {
            db.routineDao().insertRoutine(
                RoutineEntity(
                    name = "Good Morning Briefing",
                    triggerPhrase = "good morning",
                    stepsJson = RoutineStep.listToJson(
                        listOf(
                            RoutineStep(RoutineStepType.WEATHER, ""),
                            RoutineStep(RoutineStepType.REMINDERS, ""),
                            RoutineStep(RoutineStepType.NEWS_BRIEFING, "Top 3 world and tech headlines today")
                        )
                    ),
                    isEnabled = true
                )
            )
            db.routineDao().insertRoutine(
                RoutineEntity(
                    name = "শুভ সকাল ব্রিফিং",
                    triggerPhrase = "শুভ সকাল",
                    stepsJson = RoutineStep.listToJson(
                        listOf(
                            RoutineStep(RoutineStepType.WEATHER, ""),
                            RoutineStep(RoutineStepType.REMINDERS, ""),
                            RoutineStep(RoutineStepType.AI_PROMPT, "বাংলায় আজকের দিনের জন্য সংক্ষিপ্ত অনুপ্রেরণামূলক বার্তা ও খবর দাও।")
                        )
                    ),
                    isEnabled = true
                )
            )
            db.routineDao().insertRoutine(
                RoutineEntity(
                    name = "Tactical Night Mode",
                    triggerPhrase = "night mode",
                    stepsJson = RoutineStep.listToJson(
                        listOf(
                            RoutineStep(RoutineStepType.FLASHLIGHT_OFF, ""),
                            RoutineStep(RoutineStepType.REMINDERS, ""),
                            RoutineStep(RoutineStepType.AI_PROMPT, "Give a concise end-of-day recap and tomorrow readiness checklist.")
                        )
                    ),
                    isEnabled = true
                )
            )
        }
        if (db.pluginDao().count() == 0) {
            db.pluginDao().insertPlugin(
                PluginCommandEntity(
                    name = "Quick Bangla Translate",
                    triggerPhrase = "translate bangla",
                    actionType = PluginActionType.AI_PROMPT.name,
                    payload = "Translate the user's message naturally into clear Bengali with English pronunciation notes."
                )
            )
            db.pluginDao().insertPlugin(
                PluginCommandEntity(
                    name = "Launch YouTube Tech",
                    triggerPhrase = "tech videos",
                    actionType = PluginActionType.YOUTUBE_SEARCH.name,
                    payload = "latest AI robotics news"
                )
            )
        }
    }

    suspend fun addMessage(
        role: MessageRole,
        content: String,
        mode: InteractionMode = InteractionMode.HUD,
        citations: List<GroundingCitation> = emptyList()
    ): Long = db.chatDao().insertMessage(
        ChatMessageEntity(
            role = role.name,
            content = content,
            mode = mode.name,
            citationsJson = CitationSerializer.toJson(citations)
        )
    )

    suspend fun getRecentMessages(limit: Int = 10): List<ChatMessageEntity> =
        db.chatDao().getRecentMessages(limit).reversed()

    suspend fun clearChatHistory() {
        db.chatDao().clearAll()
        logAction("core/chat", "Cleared conversation transcript", UndoActionType.NONE)
    }

    suspend fun addMemory(
        category: MemoryCategory,
        key: String,
        value: String,
        source: String = "Manual"
    ): Long {
        val id = db.memoryDao().insertMemory(
            MemoryEntryEntity(
                category = category.name,
                memoryKey = key.trim(),
                memoryValue = value.trim(),
                source = source
            )
        )
        logAction(
            moduleName = "memory/memory_manager",
            description = "Stored memory: $key",
            undoType = UndoActionType.DELETE_MEMORY,
            undoPayload = id.toString(),
            canUndo = true
        )
        return id
    }

    suspend fun updateMemory(entry: MemoryEntryEntity) {
        db.memoryDao().updateMemory(entry.copy(updatedAt = System.currentTimeMillis()))
        logAction("memory/memory_manager", "Updated memory: ${entry.memoryKey}")
    }

    suspend fun deleteMemory(entry: MemoryEntryEntity) {
        db.memoryDao().deleteMemoryById(entry.id)
        val payload = JSONObject().apply {
            put("category", entry.category)
            put("key", entry.memoryKey)
            put("value", entry.memoryValue)
            put("source", entry.source)
        }.toString()
        logAction(
            moduleName = "memory/memory_manager",
            description = "Deleted memory: ${entry.memoryKey}",
            undoType = UndoActionType.RESTORE_MEMORY,
            undoPayload = payload,
            canUndo = true
        )
    }

    suspend fun clearAllMemories() {
        db.memoryDao().clearAll()
        logAction("memory/memory_manager", "Purged entire Long-Term Memory Vault")
    }

    suspend fun getAllMemoriesOnce(): List<MemoryEntryEntity> = db.memoryDao().getAllMemoriesOnce()

    suspend fun addReminder(title: String, note: String, triggerAtMillis: Long, isAlarm: Boolean): Long {
        val id = db.reminderDao().insertReminder(
            ReminderEntity(
                title = title.trim(),
                note = note.trim(),
                triggerAtMillis = triggerAtMillis,
                isAlarm = isAlarm
            )
        )
        logAction(
            moduleName = "actions/reminder",
            description = "Scheduled ${if (isAlarm) "alarm" else "reminder"}: $title",
            undoType = UndoActionType.DELETE_REMINDER,
            undoPayload = id.toString(),
            canUndo = true
        )
        return id
    }

    suspend fun toggleReminderComplete(reminder: ReminderEntity) {
        db.reminderDao().updateReminder(reminder.copy(isCompleted = !reminder.isCompleted))
        logAction(
            "actions/reminder",
            "${if (!reminder.isCompleted) "Completed" else "Reopened"} reminder: ${reminder.title}"
        )
    }

    suspend fun deleteReminder(reminder: ReminderEntity) {
        db.reminderDao().deleteReminderById(reminder.id)
        val payload = JSONObject().apply {
            put("title", reminder.title)
            put("note", reminder.note)
            put("triggerAtMillis", reminder.triggerAtMillis)
            put("isAlarm", reminder.isAlarm)
        }.toString()
        logAction(
            moduleName = "actions/reminder",
            description = "Deleted reminder: ${reminder.title}",
            undoType = UndoActionType.RESTORE_REMINDER,
            undoPayload = payload,
            canUndo = true
        )
    }

    suspend fun getPendingRemindersOnce(): List<ReminderEntity> = db.reminderDao().getPendingRemindersOnce()

    suspend fun insertScheduledPhotoJob(job: ScheduledPhotoJobEntity): Long {
        val id = db.scheduledPhotoDao().insertJob(job)
        logAction(
            moduleName = "scheduler/photo_sender",
            description = "Scheduled photo delivery #$id (${job.recipientName.ifBlank { "Multi-Platform" }})"
        )
        return id
    }

    suspend fun updateScheduledPhotoJobStatus(id: Long, status: ScheduledPhotoStatus, note: String = "") {
        db.scheduledPhotoDao().updateJobStatus(id, status.name, note)
    }

    suspend fun getScheduledPhotoJobById(id: Long): ScheduledPhotoJobEntity? =
        db.scheduledPhotoDao().getJobById(id)

    suspend fun getPendingScheduledPhotoJobsOnce(): List<ScheduledPhotoJobEntity> =
        db.scheduledPhotoDao().getPendingJobsOnce()

    suspend fun getWaitingForUnlockPhotoJobsOnce(): List<ScheduledPhotoJobEntity> =
        db.scheduledPhotoDao().getWaitingForUnlockJobsOnce()

    suspend fun deleteScheduledPhotoJob(id: Long) {
        db.scheduledPhotoDao().deleteJobById(id)
        logAction("scheduler/photo_sender", "Removed scheduled photo job #$id")
    }

    suspend fun insertYouTubeViralMessage(message: YouTubeViralMessageEntity): Long =
        db.youTubeStudioDao().insertViralMessage(message)

    suspend fun markYouTubeMessageRead(id: Long) =
        db.youTubeStudioDao().markMessageRead(id)

    suspend fun markAllYouTubeMessagesRead() =
        db.youTubeStudioDao().markAllMessagesRead()

    suspend fun deleteYouTubeViralMessage(id: Long) =
        db.youTubeStudioDao().deleteViralMessageById(id)

    suspend fun insertYouTubeScheduledUpload(upload: YouTubeScheduledUploadEntity): Long {
        val id = db.youTubeStudioDao().insertScheduledUpload(upload)
        logAction("yt_studio/scheduler", "Scheduled YouTube upload: ${upload.title}")
        return id
    }

    suspend fun updateYouTubeUploadStatus(id: Long, status: String) =
        db.youTubeStudioDao().updateUploadStatus(id, status)

    suspend fun deleteYouTubeScheduledUpload(id: Long) =
        db.youTubeStudioDao().deleteScheduledUploadById(id)

    suspend fun saveRoutine(routine: RoutineEntity): Long {
        val id = db.routineDao().insertRoutine(routine)
        logAction("actions/routines", "Saved routine: ${routine.name}")
        return id
    }

    suspend fun updateRoutine(routine: RoutineEntity) = db.routineDao().updateRoutine(routine)

    suspend fun deleteRoutine(id: Long, name: String) {
        db.routineDao().deleteRoutineById(id)
        logAction("actions/routines", "Deleted routine: $name")
    }

    suspend fun getEnabledRoutinesOnce(): List<RoutineEntity> = db.routineDao().getEnabledRoutinesOnce()

    suspend fun savePlugin(plugin: PluginCommandEntity): Long {
        val id = db.pluginDao().insertPlugin(plugin)
        logAction("core/plugin_loader", "Registered plugin command: ${plugin.name}")
        return id
    }

    suspend fun updatePlugin(plugin: PluginCommandEntity) = db.pluginDao().updatePlugin(plugin)

    suspend fun deletePlugin(id: Long, name: String) {
        db.pluginDao().deletePluginById(id)
        logAction("core/plugin_loader", "Removed plugin command: $name")
    }

    suspend fun getEnabledPluginsOnce(): List<PluginCommandEntity> = db.pluginDao().getEnabledPluginsOnce()

    suspend fun logAction(
        moduleName: String,
        description: String,
        undoType: UndoActionType = UndoActionType.NONE,
        undoPayload: String = "",
        canUndo: Boolean = false
    ) {
        db.actionLogDao().insertLog(
            ActionLogEntity(
                moduleName = moduleName,
                description = description,
                undoType = undoType.name,
                undoPayload = undoPayload,
                canUndo = canUndo
            )
        )
    }

    suspend fun performUndo(
        log: ActionLogEntity,
        onToggleFlashlight: ((Boolean) -> Unit)? = null
    ): String {
        val type = runCatching { UndoActionType.valueOf(log.undoType) }
            .getOrDefault(UndoActionType.NONE)
        val result = when (type) {
            UndoActionType.DELETE_MEMORY -> {
                val id = log.undoPayload.toLongOrNull()
                if (id != null) {
                    db.memoryDao().deleteMemoryById(id)
                    "Undone: removed newly added memory entry."
                } else "Cannot undo memory entry."
            }
            UndoActionType.RESTORE_MEMORY -> {
                val obj = runCatching { JSONObject(log.undoPayload) }.getOrNull()
                if (obj != null) {
                    db.memoryDao().insertMemory(
                        MemoryEntryEntity(
                            category = obj.optString("category", MemoryCategory.FACT.name),
                            memoryKey = obj.optString("key", "Restored"),
                            memoryValue = obj.optString("value", ""),
                            source = obj.optString("source", "Undo Restore")
                        )
                    )
                    "Undone: restored memory entry '${obj.optString("key")}'."
                } else "Failed to restore memory."
            }
            UndoActionType.DELETE_REMINDER -> {
                val id = log.undoPayload.toLongOrNull()
                if (id != null) {
                    db.reminderDao().deleteReminderById(id)
                    "Undone: cancelled reminder."
                } else "Cannot undo reminder."
            }
            UndoActionType.RESTORE_REMINDER -> {
                val obj = runCatching { JSONObject(log.undoPayload) }.getOrNull()
                if (obj != null) {
                    db.reminderDao().insertReminder(
                        ReminderEntity(
                            title = obj.optString("title", "Restored Reminder"),
                            note = obj.optString("note", ""),
                            triggerAtMillis = obj.optLong("triggerAtMillis", System.currentTimeMillis() + 3600_000L),
                            isAlarm = obj.optBoolean("isAlarm", false)
                        )
                    )
                    "Undone: restored reminder '${obj.optString("title")}'."
                } else "Failed to restore reminder."
            }
            UndoActionType.TOGGLE_FLASHLIGHT -> {
                val previousState = log.undoPayload.toBooleanStrictOrNull() ?: false
                onToggleFlashlight?.invoke(previousState)
                "Undone: flashlight restored to ${if (previousState) "ON" else "OFF"}."
            }
            UndoActionType.NONE -> "This action cannot be reversed."
        }
        db.actionLogDao().markUndone(log.id)
        return result
    }

    suspend fun clearActionLogs() = db.actionLogDao().clearLogs()

    suspend fun updateSettings(transform: (AssistantSettings) -> AssistantSettings) {
        preferences.updateSettings(transform)
    }

    suspend fun exportSessionAndMemoryJson(): String {
        val currentSettings = preferences.settingsFlow.first()
        val mems = db.memoryDao().getAllMemoriesOnce()
        val rems = db.reminderDao().getPendingRemindersOnce()
        val routs = db.routineDao().getEnabledRoutinesOnce()
        val plugs = db.pluginDao().getEnabledPluginsOnce()
        val msgs = db.chatDao().getRecentMessages(50).reversed()
        val logs = db.actionLogDao().getRecentLogsOnce()

        val root = JSONObject().apply {
            put("app", "Mark-LVII (JARVIS AI Assistant)")
            put("exportedAt", System.currentTimeMillis())
            put("settings", JSONObject().apply {
                put("wakeWord", currentSettings.wakeWord)
                put("languageMode", currentSettings.languageMode)
                put("userCity", currentSettings.userCity)
                put("llmProvider", currentSettings.llmProvider)
                put("ttsProvider", currentSettings.ttsProvider)
            })
            put("memoryVault", JSONArray().apply {
                mems.forEach { m ->
                    put(JSONObject().apply {
                        put("category", m.category)
                        put("key", m.memoryKey)
                        put("value", m.memoryValue)
                        put("source", m.source)
                    })
                }
            })
            put("pendingReminders", JSONArray().apply {
                rems.forEach { r ->
                    put(JSONObject().apply {
                        put("title", r.title)
                        put("note", r.note)
                        put("triggerAtMillis", r.triggerAtMillis)
                        put("isAlarm", r.isAlarm)
                    })
                }
            })
            put("routines", JSONArray().apply {
                routs.forEach { rt ->
                    put(JSONObject().apply {
                        put("name", rt.name)
                        put("triggerPhrase", rt.triggerPhrase)
                        put("steps", JSONArray(rt.stepsJson))
                    })
                }
            })
            put("plugins", JSONArray().apply {
                plugs.forEach { p ->
                    put(JSONObject().apply {
                        put("name", p.name)
                        put("triggerPhrase", p.triggerPhrase)
                        put("actionType", p.actionType)
                        put("payload", p.payload)
                    })
                }
            })
            put("recentMessages", JSONArray().apply {
                msgs.forEach { msg ->
                    put(JSONObject().apply {
                        put("role", msg.role)
                        put("mode", msg.mode)
                        put("content", msg.content)
                        put("timestamp", msg.timestamp)
                    })
                }
            })
            put("recentLogs", JSONArray().apply {
                logs.forEach { l ->
                    put(JSONObject().apply {
                        put("module", l.moduleName)
                        put("description", l.description)
                        put("timestamp", l.timestamp)
                    })
                }
            })
        }
        return root.toString(2)
    }
}
