package com.example.core.scheduler

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.JarvisDatabase
import com.example.data.ScheduledPhotoStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val TAG = "ScheduledPhotoReceiver"

/**
 * Receives exact alarms from AlarmManager for scheduled photo deliveries,
 * handles quick "Cancel" clicks from lock-screen notifications, and reschedules
 * all pending jobs from Room DB after device reboot or app update.
 */
class ScheduledPhotoReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        Log.d(TAG, "Received broadcast action=$action")

        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        ScheduledPhotoAlarmManager.rescheduleAllPendingJobs(context.applicationContext)
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to reschedule jobs after $action", e)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            ScheduledPhotoAlarmManager.ACTION_CANCEL_SCHEDULED_PHOTO -> {
                val jobId = intent.getLongExtra(ScheduledPhotoAlarmManager.EXTRA_JOB_ID, -1L)
                if (jobId > 0L) {
                    ScheduledPhotoAlarmManager.cancelAlarm(context, jobId)
                    val pendingResult = goAsync()
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            val db = JarvisDatabase.getInstance(context.applicationContext)
                            db.scheduledPhotoDao().updateJobStatus(
                                id = jobId,
                                status = ScheduledPhotoStatus.CANCELLED.name,
                                note = "Cancelled from notification"
                            )
                            val cancelIntent = Intent(context, ScheduledPhotoExecutionService::class.java).apply {
                                this.action = ScheduledPhotoExecutionService.ACTION_CANCEL_JOB
                                putExtra(ScheduledPhotoAlarmManager.EXTRA_JOB_ID, jobId)
                            }
                            runCatching { context.startService(cancelIntent) }
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }
            }

            ScheduledPhotoAlarmManager.ACTION_TRIGGER_SCHEDULED_PHOTO -> {
                val jobId = intent.getLongExtra(ScheduledPhotoAlarmManager.EXTRA_JOB_ID, -1L)
                if (jobId <= 0L) return

                val serviceIntent = Intent(context, ScheduledPhotoExecutionService::class.java).apply {
                    this.action = ScheduledPhotoExecutionService.ACTION_ALARM_TRIGGERED
                    putExtra(ScheduledPhotoAlarmManager.EXTRA_JOB_ID, jobId)
                }
                runCatching {
                    ContextCompat.startForegroundService(context, serviceIntent)
                }.onFailure { err ->
                    Log.e(TAG, "Failed to start ScheduledPhotoExecutionService for job #$jobId", err)
                }
            }
        }
    }
}
