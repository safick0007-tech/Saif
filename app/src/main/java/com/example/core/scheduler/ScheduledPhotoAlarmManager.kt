package com.example.core.scheduler

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.example.data.JarvisDatabase

private const val TAG = "ScheduledPhotoAlarm"

object ScheduledPhotoAlarmManager {

    const val ACTION_TRIGGER_SCHEDULED_PHOTO = "com.example.action.TRIGGER_SCHEDULED_PHOTO"
    const val ACTION_CANCEL_SCHEDULED_PHOTO = "com.example.action.CANCEL_SCHEDULED_PHOTO"
    const val EXTRA_JOB_ID = "extra_scheduled_photo_job_id"

    private const val REQUEST_CODE_OFFSET = 72000

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
    }

    fun openExactAlarmSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return runCatching {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrElse {
            runCatching {
                val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
                true
            }.getOrDefault(false)
        }
    }

    fun buildAlarmPendingIntent(context: Context, jobId: Long): PendingIntent {
        val intent = Intent(context, ScheduledPhotoReceiver::class.java).apply {
            action = ACTION_TRIGGER_SCHEDULED_PHOTO
            putExtra(EXTRA_JOB_ID, jobId)
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_OFFSET + jobId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun scheduleExactAlarm(
        context: Context,
        jobId: Long,
        triggerAtMillis: Long
    ): Boolean {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        val pendingIntent = buildAlarmPendingIntent(context, jobId)
        val safeTrigger = triggerAtMillis.coerceAtLeast(System.currentTimeMillis() + 2_000L)

        return try {
            if (canScheduleExactAlarms(context)) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    safeTrigger,
                    pendingIntent
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    safeTrigger,
                    pendingIntent
                )
            }
            true
        } catch (se: SecurityException) {
            Log.w(TAG, "Exact alarm permission missing, falling back to inexact allowWhileIdle", se)
            runCatching {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    safeTrigger,
                    pendingIntent
                )
                true
            }.getOrDefault(false)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to schedule photo alarm #$jobId", e)
            false
        }
    }

    fun cancelAlarm(context: Context, jobId: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildAlarmPendingIntent(context, jobId)
        runCatching {
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }

    suspend fun rescheduleAllPendingJobs(context: Context): Int {
        val db = JarvisDatabase.getInstance(context.applicationContext)
        val pendingJobs = db.scheduledPhotoDao().getPendingJobsOnce()
        val now = System.currentTimeMillis()
        var count = 0
        pendingJobs.forEach { job ->
            val triggerAt = if (job.scheduledAtMillis <= now) now + 5_000L else job.scheduledAtMillis
            if (scheduleExactAlarm(context, job.id, triggerAt)) {
                count++
            }
        }
        Log.i(TAG, "Rescheduled $count pending photo delivery job(s)")
        return count
    }
}
