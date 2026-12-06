package com.example.core.ytstudio

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.ai.JarvisAiEngine
import com.example.data.JarvisDatabase
import com.example.data.JarvisPreferences
import com.example.data.YouTubeViralMessageEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TAG = "YouTubeStudioScheduler"
const val YT_STUDIO_CHANNEL_ID = "mark_lvii_yt_viral_studio"
const val EXTRA_OPEN_YT_STUDIO = "extra_open_yt_studio"
const val EXTRA_YT_STUDIO_SUBTAB = "extra_yt_studio_subtab"

class YouTubeStudioAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action.orEmpty()
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        scope.launch {
            try {
                when (action) {
                    YouTubeStudioScheduler.ACTION_PUBLISH_REMINDER -> {
                        val uploadId = intent.getLongExtra("upload_id", -1L)
                        val title = intent.getStringExtra("upload_title").orEmpty()
                            .ifBlank { "আপনার সিডিউল করা ইউটিউব ভিডিও" }
                        val reason = intent.getStringExtra("peak_reason").orEmpty()
                            .ifBlank { "সেরা ভাইরাল প্রাইম-টাইম এখন!" }
                        val db = JarvisDatabase.getInstance(appContext)
                        if (uploadId > 0L) {
                            db.youTubeStudioDao().updateUploadStatus(uploadId, "READY")
                        }
                        db.youTubeStudioDao().insertViralMessage(
                            YouTubeViralMessageEntity(
                                messageType = ViralMessageType.SCHEDULE.name,
                                headline = "⏰ ভিডিও পাবলিশের সেরা সময়: ${title.take(40)}",
                                summaryBn = "$reason — এখন YouTube-এ Schedule/Unlisted থেকে পাবলিশ করার সেরা মুহূর্ত!",
                                bodyDetailBn = "ভিডিও: $title\nকারণ: $reason\n\nসিডিউল ট্যাবে গিয়ে ১ ট্যাপে YouTube-এ পাঠিয়ে Schedule/Publish করুন।",
                                topicQuery = title,
                                isRead = false,
                                isFromAutoRadar = true
                            )
                        )
                        YouTubeStudioScheduler.postStudioNotification(
                            context = appContext,
                            notificationId = (7200 + (uploadId % 500).toInt()),
                            title = "⏰ পিক-টাইম পাবলিশ অ্যালার্ট!",
                            body = "$title — এখনই YouTube-এ ছাড়ার সেরা সময় ($reason)",
                            subTabName = StudioSubTab.SCHEDULER.name
                        )
                    }

                    YouTubeStudioScheduler.ACTION_AUTO_VIRAL_RADAR,
                    Intent.ACTION_BOOT_COMPLETED -> {
                        val profile = YouTubeChannelProfileStore.load(appContext)
                        if (!profile.autoRadarEnabled) return@launch

                        // Always re-arm next periodic radar scan
                        YouTubeStudioScheduler.scheduleNextAutoRadar(appContext, profile)

                        if (action == Intent.ACTION_BOOT_COMPLETED) return@launch

                        if (!YouTubeStudioScheduler.isNetworkOnline(appContext)) {
                            // Offline: mark pending so auto-sync fires immediately once network returns!
                            YouTubeChannelProfileStore.markPendingOfflineSync(appContext, true)
                            Log.i(TAG, "Device offline during auto-radar; queued for instant online sync.")
                            return@launch
                        }

                        val settings = runCatching {
                            JarvisPreferences(appContext).settingsFlow.first()
                        }.getOrNull()
                        val aiEngine = JarvisAiEngine().apply {
                            if (settings != null) updateRuntimeConfig(settings)
                        }
                        val studioEngine = YouTubeViralStudioEngine(aiEngine)
                        val result = studioEngine.scanLiveViralTrends(
                            profile = profile,
                            settings = settings,
                            isAutoRadar = true
                        )
                        val db = JarvisDatabase.getInstance(appContext)
                        db.youTubeStudioDao().insertViralMessage(result.inboxMessage)
                        YouTubeChannelProfileStore.markScannedNow(appContext)

                        YouTubeStudioScheduler.postStudioNotification(
                            context = appContext,
                            notificationId = 7101,
                            title = result.inboxMessage.headline,
                            body = result.inboxMessage.summaryBn,
                            subTabName = StudioSubTab.INBOX.name
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "YouTubeStudioAlarmReceiver error: ${e.message}", e)
            } finally {
                pendingResult.finish()
            }
        }
    }
}

object YouTubeStudioScheduler {
    const val ACTION_AUTO_VIRAL_RADAR = "com.example.ytstudio.ACTION_AUTO_VIRAL_RADAR"
    const val ACTION_PUBLISH_REMINDER = "com.example.ytstudio.ACTION_PUBLISH_REMINDER"

    private const val REQ_CODE_AUTO_RADAR = 8901

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                YT_STUDIO_CHANNEL_ID,
                "JARVIS YouTube Viral Studio",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Auto viral YouTube trend alerts, AI video prompts, and peak-time publish reminders"
                enableVibration(true)
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.createNotificationChannel(channel)
        }
    }

    fun isNetworkOnline(context: Context): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }.getOrDefault(false)
    }

    fun scheduleNextAutoRadar(context: Context, profile: YouTubeChannelProfile) {
        ensureChannel(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, YouTubeStudioAlarmReceiver::class.java).apply {
            action = ACTION_AUTO_VIRAL_RADAR
        }
        val pi = PendingIntent.getBroadcast(
            context,
            REQ_CODE_AUTO_RADAR,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (!profile.autoRadarEnabled) {
            runCatching { alarmManager.cancel(pi) }
            return
        }
        val intervalMs = profile.scanIntervalHours.coerceIn(1, 24) * 3_600_000L
        val triggerAt = System.currentTimeMillis() + intervalMs
        runCatching {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }.onFailure {
            Log.w(TAG, "Failed to schedule auto viral radar: ${it.message}")
        }
    }

    fun schedulePublishReminder(
        context: Context,
        uploadId: Long,
        title: String,
        peakReason: String,
        triggerAtMillis: Long
    ) {
        ensureChannel(context)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, YouTubeStudioAlarmReceiver::class.java).apply {
            action = ACTION_PUBLISH_REMINDER
            putExtra("upload_id", uploadId)
            putExtra("upload_title", title)
            putExtra("peak_reason", peakReason)
        }
        val reqCode = 9100 + (uploadId % 1000).toInt()
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val safeTrigger = triggerAtMillis.coerceAtLeast(System.currentTimeMillis() + 5_000L)
        runCatching {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pi)
        }.onFailure {
            Log.w(TAG, "Failed to schedule publish reminder: ${it.message}")
        }
    }

    fun postStudioNotification(
        context: Context,
        notificationId: Int,
        title: String,
        body: String,
        subTabName: String = StudioSubTab.INBOX.name
    ): Boolean {
        ensureChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return runCatching {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_YT_STUDIO, true)
                putExtra(EXTRA_YT_STUDIO_SUBTAB, subTabName)
            }
            val contentPending = PendingIntent.getActivity(
                context,
                notificationId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(context, YT_STUDIO_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(contentPending)
                .build()
            NotificationManagerCompat.from(context).notify(notificationId, notif)
            true
        }.getOrDefault(false)
    }
}

/**
 * Zero-setup Direct YouTube Schedule/Unlisted Share & Channel Creation Launcher.
 */
object YouTubeDirectPublishHelper {

    fun copyToClipboard(context: Context, label: String, text: String) {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        }
    }

    fun launchYouTubeUploadShare(
        context: Context,
        videoUriString: String,
        title: String,
        description: String,
        tagsCsv: String
    ): Boolean {
        val fullSeoBlock = buildString {
            if (title.isNotBlank()) append("Title: $title\n\n")
            if (description.isNotBlank()) append("$description\n\n")
            if (tagsCsv.isNotBlank()) append("Tags: $tagsCsv")
        }.trim()
        if (fullSeoBlock.isNotBlank()) {
            copyToClipboard(context, "JARVIS YouTube SEO Pack", fullSeoBlock)
        }

        val parsedUri = videoUriString.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
        if (parsedUri != null) {
            // Try direct YouTube upload intent first
            val ytIntent = Intent(Intent.ACTION_SEND).apply {
                type = "video/*"
                putExtra(Intent.EXTRA_STREAM, parsedUri)
                if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
                if (description.isNotBlank()) putExtra(Intent.EXTRA_TEXT, description)
                `package` = "com.google.android.youtube"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val directOk = runCatching {
                context.startActivity(ytIntent)
                true
            }.getOrDefault(false)
            if (directOk) return true

            // Safe fallback share chooser so user can pick YouTube or YouTube Studio
            val chooser = Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = "video/*"
                    putExtra(Intent.EXTRA_STREAM, parsedUri)
                    if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
                    if (description.isNotBlank()) putExtra(Intent.EXTRA_TEXT, description)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
                "YouTube-এ Schedule/Unlisted আপলোড করুন"
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return runCatching {
                context.startActivity(chooser)
                true
            }.getOrDefault(false)
        }

        // If no local video selected yet, open YouTube Studio or YouTube upload page directly
        return openYouTubeStudioOrApp(context)
    }

    fun openYouTubeStudioOrApp(context: Context): Boolean {
        val studioLaunch = context.packageManager.getLaunchIntentForPackage("com.google.android.apps.youtube.creator")
        if (studioLaunch != null) {
            studioLaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching { context.startActivity(studioLaunch); true }.getOrDefault(false)
        }
        val ytLaunch = context.packageManager.getLaunchIntentForPackage("com.google.android.youtube")
        if (ytLaunch != null) {
            ytLaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching { context.startActivity(ytLaunch); true }.getOrDefault(false)
        }
        return runCatching {
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://studio.youtube.com")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(webIntent)
            true
        }.getOrDefault(false)
    }

    fun launchYouTubeChannelCreation(context: Context): Boolean {
        val ytLaunch = context.packageManager.getLaunchIntentForPackage("com.google.android.youtube")
        if (ytLaunch != null) {
            ytLaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching { context.startActivity(ytLaunch); true }.getOrDefault(false)
        }
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://m.youtube.com/create_channel")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
