package com.example.core.scheduler

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.accessibility.JarvisAccessibilityBridge
import com.example.data.JarvisDatabase
import com.example.data.JarvisPreferences
import com.example.data.ScheduledPhotoJobEntity
import com.example.data.ScheduledPhotoStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val TAG = "ScheduledPhotoExecSvc"

/**
 * Foreground Service (`dataSync`) that orchestrates:
 * 1. Lock-Screen Voice Unlock Alert (15s PARTIAL_WAKE_LOCK + USAGE_ALARM TTS calling user by name)
 *    with a high-priority lock-screen notification ("Cancel" button) and dynamic `ACTION_USER_PRESENT`
 *    unlock listener so jobs auto-execute immediately when the user unlocks the phone.
 * 2. Sequential Multi-Platform Auto-Sender (`ACTION_SEND` / `ACTION_SEND_MULTIPLE` via FileProvider)
 *    staggered 6-8 seconds between platforms, armed with one-shot `JarvisAccessibilityService` click
 *    and a 10-second polite voice fallback if Send cannot be auto-clicked.
 */
class ScheduledPhotoExecutionService : Service() {

    companion object {
        const val CHANNEL_ID = "mark_lvii_scheduled_photos"
        const val NOTIFICATION_ID = 4721

        const val ACTION_ALARM_TRIGGERED = "com.example.scheduler.ACTION_ALARM_TRIGGERED"
        const val ACTION_RUN_JOB_NOW = "com.example.scheduler.ACTION_RUN_JOB_NOW"
        const val ACTION_USER_UNLOCKED_CHECK = "com.example.scheduler.ACTION_USER_UNLOCKED_CHECK"
        const val ACTION_CANCEL_JOB = "com.example.scheduler.ACTION_CANCEL_JOB"

        private const val LOCK_ALERT_WAKE_TIMEOUT_MS = 15_000L
        private const val PLATFORM_AUTO_SEND_TIMEOUT_MS = 15_000L
        private const val FALLBACK_CHECK_MS = 10_000L
        private const val PLATFORM_STAGGER_DELAY_MS = 7_000L

        fun startRunNow(context: Context, jobId: Long) {
            val intent = Intent(context, ScheduledPhotoExecutionService::class.java).apply {
                action = ACTION_RUN_JOB_NOW
                putExtra(ScheduledPhotoAlarmManager.EXTRA_JOB_ID, jobId)
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun notifyUserUnlockedIfPending(context: Context) {
            val intent = Intent(context, ScheduledPhotoExecutionService::class.java).apply {
                action = ACTION_USER_UNLOCKED_CHECK
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val executionMutex = Mutex()
    private var unlockReceiverRegistered = false
    private var activeWaitJobId: Long = -1L

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_USER_PRESENT) {
                Log.i(TAG, "Phone unlocked (ACTION_USER_PRESENT) -> executing WAITING_FOR_UNLOCK photo jobs")
                serviceScope.launch {
                    processAllWaitingForUnlockJobs()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureNotificationChannel()
        val jobId = intent?.getLongExtra(ScheduledPhotoAlarmManager.EXTRA_JOB_ID, -1L) ?: -1L
        val action = intent?.action ?: ACTION_USER_UNLOCKED_CHECK

        startForegroundSafely(
            buildNotification(
                title = "JARVIS Scheduled Photo Delivery",
                body = "Preparing scheduled photo dispatch...",
                cancelJobId = jobId.takeIf { it > 0L }
            )
        )

        when (action) {
            ACTION_ALARM_TRIGGERED -> {
                if (jobId > 0L) {
                    serviceScope.launch { handleAlarmTriggered(jobId) }
                } else {
                    serviceScope.launch { stopIfNothingPending() }
                }
            }

            ACTION_RUN_JOB_NOW -> {
                if (jobId > 0L) {
                    serviceScope.launch {
                        val db = JarvisDatabase.getInstance(applicationContext)
                        val job = db.scheduledPhotoDao().getJobById(jobId)
                        if (job != null) {
                            executeJobSequentially(job)
                        }
                        stopIfNothingPending()
                    }
                } else {
                    serviceScope.launch { stopIfNothingPending() }
                }
            }

            ACTION_USER_UNLOCKED_CHECK -> {
                serviceScope.launch { processAllWaitingForUnlockJobs() }
            }

            ACTION_CANCEL_JOB -> {
                if (jobId > 0L) {
                    JarvisAccessibilityBridge.clearPendingScheduledAutoSend("Scheduled photo cancelled")
                    if (activeWaitJobId == jobId) activeWaitJobId = -1L
                }
                serviceScope.launch { stopIfNothingPending() }
            }
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        unregisterUnlockReceiverSafely()
        JarvisAccessibilityBridge.clearPendingScheduledAutoSend()
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun handleAlarmTriggered(jobId: Long) {
        val db = JarvisDatabase.getInstance(applicationContext)
        val job = db.scheduledPhotoDao().getJobById(jobId)
        if (job == null || job.status == ScheduledPhotoStatus.CANCELLED.name || job.status == ScheduledPhotoStatus.COMPLETED.name) {
            stopIfNothingPending()
            return
        }

        val settings = JarvisPreferences(applicationContext).settingsFlow.first()
        val isBangla = settings.languageMode != "EN"
        val userName = settings.userDisplayName.trim().ifBlank { "সফিক" }

        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isLocked = keyguard?.isKeyguardLocked == true

        if (isLocked) {
            Log.i(TAG, "Device is LOCKED for job #$jobId — firing voice unlock alert and waiting for ACTION_USER_PRESENT")
            activeWaitJobId = jobId
            db.scheduledPhotoDao().updateJobStatus(
                id = jobId,
                status = ScheduledPhotoStatus.WAITING_FOR_UNLOCK.name,
                note = "Waiting for unlock to send photos"
            )
            registerUnlockReceiverSafely()

            val platformsLabel = buildPlatformsLabel(job)
            val notifTitle = if (isBangla) "$userName, ফোনের লক খুলে দিন" else "$userName, Unlock Phone to Send Photos"
            val notifBody = if (isBangla) {
                "শিডিউল করা ছবিগুলো ($platformsLabel) পাঠাতে লক খুলুন। আনলক করলেই অটো-সেন্ড শুরু হবে।"
            } else {
                "Unlock to auto-send scheduled photos to $platformsLabel."
            }
            updateNotification(notifTitle, notifBody, cancelJobId = jobId)

            // Acquire brief 15s PARTIAL_WAKE_LOCK strictly for speaking the unlock alert aloud
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            val wakeLock = runCatching {
                pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "marklvii:ScheduledPhotoUnlockAlert")
            }.getOrNull()
            try {
                runCatching { wakeLock?.acquire(LOCK_ALERT_WAKE_TIMEOUT_MS) }
                val prompt = ScheduledVoiceAlertPlayer.buildLockScreenUnlockPrompt(userName, isBangla)
                ScheduledVoiceAlertPlayer.speakBlocking(
                    context = applicationContext,
                    text = prompt,
                    overrideSilentMode = settings.overrideSilentForScheduledAlerts,
                    timeoutMs = 13_000L
                )
            } finally {
                runCatching {
                    if (wakeLock?.isHeld == true) wakeLock.release()
                }
            }

            // Re-check immediately in case user unlocked while JARVIS was speaking
            val stillLocked = keyguard?.isKeyguardLocked == true
            if (!stillLocked) {
                processAllWaitingForUnlockJobs()
            }
        } else {
            Log.i(TAG, "Device is UNLOCKED for job #$jobId — executing sequential multi-platform photo dispatch now")
            executeJobSequentially(job)
            stopIfNothingPending()
        }
    }

    private suspend fun processAllWaitingForUnlockJobs() {
        val db = JarvisDatabase.getInstance(applicationContext)
        val waitingJobs = db.scheduledPhotoDao().getWaitingForUnlockJobsOnce()
        if (waitingJobs.isEmpty()) {
            stopIfNothingPending()
            return
        }
        // Small settle delay right after keyguard dismissal so target apps launch smoothly
        delay(1_200L)
        for (job in waitingJobs) {
            val fresh = db.scheduledPhotoDao().getJobById(job.id) ?: continue
            if (fresh.status != ScheduledPhotoStatus.WAITING_FOR_UNLOCK.name) continue
            executeJobSequentially(fresh)
        }
        stopIfNothingPending()
    }

    private suspend fun executeJobSequentially(job: ScheduledPhotoJobEntity) = executionMutex.withLock {
        val db = JarvisDatabase.getInstance(applicationContext)
        val settings = JarvisPreferences(applicationContext).settingsFlow.first()
        val isBangla = settings.languageMode != "EN"
        val userName = settings.userDisplayName.trim().ifBlank { "সফিক" }

        val photoPaths = ScheduledPhotoJson.decodeStringList(job.photoPathsJson)
        val uris = ScheduledPhotoStorage.getFileProviderUris(applicationContext, photoPaths)
        if (uris.isEmpty()) {
            db.scheduledPhotoDao().updateJobStatus(
                id = job.id,
                status = ScheduledPhotoStatus.FAILED.name,
                note = "Scheduled photo files not found"
            )
            return@withLock
        }

        val targetPackages = ScheduledPhotoJson.decodeStringList(job.targetPackagesJson)
        if (targetPackages.isEmpty()) {
            db.scheduledPhotoDao().updateJobStatus(
                id = job.id,
                status = ScheduledPhotoStatus.FAILED.name,
                note = "No target platforms selected"
            )
            return@withLock
        }

        db.scheduledPhotoDao().updateJobStatus(
            id = job.id,
            status = ScheduledPhotoStatus.SENDING.name,
            note = "Dispatching ${uris.size} photo(s) to ${targetPackages.size} platform(s)..."
        )

        val dispatchedNames = mutableListOf<String>()
        val skippedNames = mutableListOf<String>()

        targetPackages.forEachIndexed { index, rawPkg ->
            val currentJob = db.scheduledPhotoDao().getJobById(job.id)
            if (currentJob == null || currentJob.status == ScheduledPhotoStatus.CANCELLED.name) {
                return@withLock
            }

            val resolvedPkg = SharePlatformCatalog.resolveInstalledPackage(applicationContext, rawPkg)
            val platformName = SharePlatformCatalog.displayNameForPackage(applicationContext, resolvedPkg ?: rawPkg)
            if (resolvedPkg == null) {
                skippedNames.add("$platformName (not installed)")
                return@forEachIndexed
            }

            updateNotification(
                title = "Sending Photos (${index + 1}/${targetPackages.size})",
                body = "Opening $platformName for ${uris.size} photo(s)...",
                cancelJobId = job.id
            )

            // Arm one-shot Accessibility auto-send (15s timeout per platform)
            JarvisAccessibilityBridge.armPendingScheduledAutoSend(
                targetPackage = resolvedPkg,
                recipientName = job.recipientName,
                timeoutMs = PLATFORM_AUTO_SEND_TIMEOUT_MS
            )

            val launched = launchShareIntent(
                targetPackage = resolvedPkg,
                uris = uris,
                caption = job.caption
            )

            if (!launched) {
                JarvisAccessibilityBridge.clearPendingScheduledAutoSend()
                skippedNames.add("$platformName (launch failed)")
                return@forEachIndexed
            }

            dispatchedNames.add(platformName)

            // Watch for up to 10 seconds to see if Accessibility auto-clicked Send/Post
            var elapsed = 0L
            var autoClicked = false
            while (elapsed < FALLBACK_CHECK_MS) {
                delay(500L)
                elapsed += 500L
                if (JarvisAccessibilityBridge.wasLastScheduledAutoSendClicked()) {
                    autoClicked = true
                    break
                }
            }

            if (!autoClicked) {
                // Graceful fallback: photos & caption are already prepared on screen — ask user to tap Send
                val fallbackMsg = ScheduledVoiceAlertPlayer.buildManualSendFallbackPrompt(isBangla)
                ScheduledVoiceAlertPlayer.speakBlocking(
                    context = applicationContext,
                    text = fallbackMsg,
                    overrideSilentMode = false,
                    timeoutMs = 7_000L
                )
                // Give user a brief moment to tap Send before moving to next app
                if (index < targetPackages.lastIndex) {
                    delay(4_000L)
                }
            } else {
                // Clean 6-8s stagger between platforms so send animation completes without dropping intents
                if (index < targetPackages.lastIndex) {
                    delay(PLATFORM_STAGGER_DELAY_MS)
                } else {
                    delay(2_500L)
                }
            }

            JarvisAccessibilityBridge.clearPendingScheduledAutoSend()
        }

        if (dispatchedNames.isNotEmpty()) {
            val note = buildString {
                append("Sent to ")
                append(dispatchedNames.joinToString(", "))
                if (skippedNames.isNotEmpty()) {
                    append(" • Skipped: ")
                    append(skippedNames.joinToString(", "))
                }
            }
            db.scheduledPhotoDao().updateJobStatus(
                id = job.id,
                status = ScheduledPhotoStatus.COMPLETED.name,
                note = note
            )
            val doneSpeech = ScheduledVoiceAlertPlayer.buildCompletionPrompt(userName, isBangla)
            ScheduledVoiceAlertPlayer.speakBlocking(
                context = applicationContext,
                text = doneSpeech,
                overrideSilentMode = false,
                timeoutMs = 8_000L
            )
        } else {
            db.scheduledPhotoDao().updateJobStatus(
                id = job.id,
                status = ScheduledPhotoStatus.FAILED.name,
                note = skippedNames.joinToString(", ").ifBlank { "No target app available" }
            )
        }
    }

    private fun launchShareIntent(
        targetPackage: String,
        uris: ArrayList<Uri>,
        caption: String
    ): Boolean {
        return try {
            // Explicitly grant URI read permission to the receiving package for every photo
            uris.forEach { uri ->
                runCatching {
                    grantUriPermission(targetPackage, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }

            val shareIntent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = "image/*"
                    putExtra(Intent.EXTRA_STREAM, uris.first())
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "image/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                }
            }

            if (caption.isNotBlank()) {
                shareIntent.putExtra(Intent.EXTRA_TEXT, caption)
            }

            val clip = ClipData.newUri(contentResolver, "scheduled_photos", uris.first())
            for (i in 1 until uris.size) {
                clip.addItem(ClipData.Item(uris[i]))
            }
            shareIntent.clipData = clip
            shareIntent.setPackage(targetPackage)
            shareIntent.addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            startActivity(shareIntent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch share intent for $targetPackage", e)
            false
        }
    }

    private suspend fun stopIfNothingPending() {
        val db = JarvisDatabase.getInstance(applicationContext)
        val waiting = db.scheduledPhotoDao().getWaitingForUnlockJobsOnce()
        if (waiting.isEmpty()) {
            unregisterUnlockReceiverSafely()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun registerUnlockReceiverSafely() {
        if (unlockReceiverRegistered) return
        val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
        runCatching {
            ContextCompat.registerReceiver(
                this,
                unlockReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            unlockReceiverRegistered = true
        }.onFailure { err ->
            Log.e(TAG, "Failed to register ACTION_USER_PRESENT receiver", err)
        }
    }

    private fun unregisterUnlockReceiverSafely() {
        if (!unlockReceiverRegistered) return
        runCatching { unregisterReceiver(unlockReceiver) }
        unlockReceiverRegistered = false
    }

    private fun buildPlatformsLabel(job: ScheduledPhotoJobEntity): String {
        val pkgs = ScheduledPhotoJson.decodeStringList(job.targetPackagesJson)
        return pkgs.joinToString(", ") {
            SharePlatformCatalog.displayNameForPackage(applicationContext, it)
        }.ifBlank { "Selected Apps" }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "JARVIS Scheduled Photo Delivery",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Lock-screen unlock alerts and live progress for scheduled photo deliveries"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                enableVibration(true)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.createNotificationChannel(channel)
        }
    }

    private fun startForegroundSafely(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(title: String, body: String, cancelJobId: Long?) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(title, body, cancelJobId))
    }

    private fun buildNotification(title: String, body: String, cancelJobId: Long?): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(contentPending)

        if (cancelJobId != null && cancelJobId > 0L) {
            val cancelIntent = Intent(this, ScheduledPhotoReceiver::class.java).apply {
                action = ScheduledPhotoAlarmManager.ACTION_CANCEL_SCHEDULED_PHOTO
                putExtra(ScheduledPhotoAlarmManager.EXTRA_JOB_ID, cancelJobId)
            }
            val cancelPending = PendingIntent.getBroadcast(
                this,
                NOTIFICATION_ID + cancelJobId.toInt(),
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Cancel", cancelPending)
        }

        return builder.build()
    }
}
