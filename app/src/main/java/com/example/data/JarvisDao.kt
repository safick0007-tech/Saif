package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_messages ORDER BY timestamp ASC")
    fun observeMessages(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentMessages(limit: Int = 12): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("DELETE FROM chat_messages")
    suspend fun clearAll()
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memory_vault ORDER BY updatedAt DESC")
    fun observeMemories(): Flow<List<MemoryEntryEntity>>

    @Query("SELECT * FROM memory_vault ORDER BY updatedAt DESC")
    suspend fun getAllMemoriesOnce(): List<MemoryEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemory(entry: MemoryEntryEntity): Long

    @Update
    suspend fun updateMemory(entry: MemoryEntryEntity)

    @Query("DELETE FROM memory_vault WHERE id = :id")
    suspend fun deleteMemoryById(id: Long)

    @Query("DELETE FROM memory_vault")
    suspend fun clearAll()
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY isCompleted ASC, triggerAtMillis ASC")
    fun observeReminders(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE isCompleted = 0 ORDER BY triggerAtMillis ASC")
    suspend fun getPendingRemindersOnce(): List<ReminderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReminder(reminder: ReminderEntity): Long

    @Update
    suspend fun updateReminder(reminder: ReminderEntity)

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun deleteReminderById(id: Long)
}

@Dao
interface RoutineDao {
    @Query("SELECT * FROM routines ORDER BY id ASC")
    fun observeRoutines(): Flow<List<RoutineEntity>>

    @Query("SELECT * FROM routines WHERE isEnabled = 1")
    suspend fun getEnabledRoutinesOnce(): List<RoutineEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRoutine(routine: RoutineEntity): Long

    @Update
    suspend fun updateRoutine(routine: RoutineEntity)

    @Query("DELETE FROM routines WHERE id = :id")
    suspend fun deleteRoutineById(id: Long)

    @Query("SELECT COUNT(*) FROM routines")
    suspend fun count(): Int
}

@Dao
interface PluginDao {
    @Query("SELECT * FROM plugin_commands ORDER BY createdAt DESC")
    fun observePlugins(): Flow<List<PluginCommandEntity>>

    @Query("SELECT * FROM plugin_commands WHERE isEnabled = 1")
    suspend fun getEnabledPluginsOnce(): List<PluginCommandEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlugin(plugin: PluginCommandEntity): Long

    @Update
    suspend fun updatePlugin(plugin: PluginCommandEntity)

    @Query("DELETE FROM plugin_commands WHERE id = :id")
    suspend fun deletePluginById(id: Long)

    @Query("SELECT COUNT(*) FROM plugin_commands")
    suspend fun count(): Int
}

@Dao
interface ActionLogDao {
    @Query("SELECT * FROM action_logs ORDER BY timestamp DESC LIMIT 100")
    fun observeLogs(): Flow<List<ActionLogEntity>>

    @Query("SELECT * FROM action_logs ORDER BY timestamp DESC LIMIT 50")
    suspend fun getRecentLogsOnce(): List<ActionLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: ActionLogEntity): Long

    @Query("UPDATE action_logs SET isUndone = 1, canUndo = 0 WHERE id = :id")
    suspend fun markUndone(id: Long)

    @Query("DELETE FROM action_logs")
    suspend fun clearLogs()
}

@Dao
interface ScheduledPhotoDao {
    @Query("SELECT * FROM scheduled_photo_jobs ORDER BY CASE status WHEN 'WAITING_FOR_UNLOCK' THEN 0 WHEN 'SENDING' THEN 1 WHEN 'PENDING' THEN 2 ELSE 3 END, scheduledAtMillis ASC")
    fun observeJobs(): Flow<List<ScheduledPhotoJobEntity>>

    @Query("SELECT * FROM scheduled_photo_jobs WHERE status = 'PENDING' ORDER BY scheduledAtMillis ASC")
    suspend fun getPendingJobsOnce(): List<ScheduledPhotoJobEntity>

    @Query("SELECT * FROM scheduled_photo_jobs WHERE status = 'WAITING_FOR_UNLOCK' ORDER BY scheduledAtMillis ASC")
    suspend fun getWaitingForUnlockJobsOnce(): List<ScheduledPhotoJobEntity>

    @Query("SELECT * FROM scheduled_photo_jobs WHERE id = :id LIMIT 1")
    suspend fun getJobById(id: Long): ScheduledPhotoJobEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertJob(job: ScheduledPhotoJobEntity): Long

    @Query("UPDATE scheduled_photo_jobs SET status = :status, lastStatusNote = :note WHERE id = :id")
    suspend fun updateJobStatus(id: Long, status: String, note: String = "")

    @Query("DELETE FROM scheduled_photo_jobs WHERE id = :id")
    suspend fun deleteJobById(id: Long)
}

@Dao
interface YouTubeStudioDao {
    @Query("SELECT * FROM yt_viral_messages ORDER BY createdAt DESC LIMIT 60")
    fun observeViralMessages(): Flow<List<YouTubeViralMessageEntity>>

    @Query("SELECT COUNT(*) FROM yt_viral_messages WHERE isRead = 0")
    fun observeUnreadViralCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertViralMessage(message: YouTubeViralMessageEntity): Long

    @Query("UPDATE yt_viral_messages SET isRead = 1 WHERE id = :id")
    suspend fun markMessageRead(id: Long)

    @Query("UPDATE yt_viral_messages SET isRead = 1")
    suspend fun markAllMessagesRead()

    @Query("DELETE FROM yt_viral_messages WHERE id = :id")
    suspend fun deleteViralMessageById(id: Long)

    @Query("SELECT * FROM yt_scheduled_uploads ORDER BY CASE status WHEN 'READY' THEN 0 WHEN 'SCHEDULED' THEN 1 ELSE 2 END, scheduledAtMillis ASC")
    fun observeScheduledUploads(): Flow<List<YouTubeScheduledUploadEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertScheduledUpload(upload: YouTubeScheduledUploadEntity): Long

    @Query("UPDATE yt_scheduled_uploads SET status = :status WHERE id = :id")
    suspend fun updateUploadStatus(id: Long, status: String)

    @Query("DELETE FROM yt_scheduled_uploads WHERE id = :id")
    suspend fun deleteScheduledUploadById(id: Long)
}
