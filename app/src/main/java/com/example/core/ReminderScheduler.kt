package com.example.core

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

private const val TAG = "ReminderScheduler"
const val JARVIS_CHANNEL_ID = "mark_lvii_reminders"

class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra("title") ?: "Mark-LVII Reminder"
        val note = intent.getStringExtra("note") ?: "Scheduled reminder alert."
        val isAlarm = intent.getBooleanExtra("isAlarm", false)
        val notificationId = intent.getIntExtra("id", (System.currentTimeMillis() % 10000).toInt())

        ReminderScheduler.ensureChannel(context)
        ReminderScheduler.postNotification(context, notificationId, title, note, isAlarm)
    }
}

object ReminderScheduler {

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                JARVIS_CHANNEL_ID,
                "Mark-LVII Reminders & Alarms",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Voice-activated reminders and proactive alerts from JARVIS"
                enableVibration(true)
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.createNotificationChannel(channel)
        }
    }

    fun scheduleReminder(
        context: Context,
        reminderId: Long,
        title: String,
        note: String,
        triggerAtMillis: Long,
        isAlarm: Boolean
    ) {
        ensureChannel(context)
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
                putExtra("id", reminderId.toInt())
                putExtra("title", title)
                putExtra("note", note.ifBlank { if (isAlarm) "JARVIS Priority Alarm" else "JARVIS Tactical Reminder" })
                putExtra("isAlarm", isAlarm)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                reminderId.toInt(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val safeTrigger = triggerAtMillis.coerceAtLeast(System.currentTimeMillis() + 2_000L)
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to schedule reminder alarm", e)
        }
    }

    fun postNotification(
        context: Context,
        notificationId: Int,
        title: String,
        body: String,
        isAlarm: Boolean
    ): Boolean {
        ensureChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return try {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val contentPending = PendingIntent.getActivity(
                context,
                notificationId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(context, JARVIS_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(if (isAlarm) "ALARM: $title" else "JARVIS: $title")
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(contentPending)
                .build()
            NotificationManagerCompat.from(context).notify(notificationId, notif)
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission not granted", e)
            false
        } catch (e: Exception) {
            Log.e(TAG, "Notification dispatch failed", e)
            false
        }
    }
}
