package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ChatMessageEntity::class,
        MemoryEntryEntity::class,
        ReminderEntity::class,
        RoutineEntity::class,
        PluginCommandEntity::class,
        ActionLogEntity::class,
        ScheduledPhotoJobEntity::class,
        YouTubeViralMessageEntity::class,
        YouTubeScheduledUploadEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class JarvisDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun memoryDao(): MemoryDao
    abstract fun reminderDao(): ReminderDao
    abstract fun routineDao(): RoutineDao
    abstract fun pluginDao(): PluginDao
    abstract fun actionLogDao(): ActionLogDao
    abstract fun scheduledPhotoDao(): ScheduledPhotoDao
    abstract fun youTubeStudioDao(): YouTubeStudioDao

    companion object {
        @Volatile
        private var INSTANCE: JarvisDatabase? = null

        fun getInstance(context: Context): JarvisDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    JarvisDatabase::class.java,
                    "mark_lvii_jarvis.db"
                ).fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
