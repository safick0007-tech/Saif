package com.example.core.notifications

import android.app.Notification
import android.app.RemoteInput
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.data.JarvisPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

private const val TAG = "JarvisNotifListener"

/**
 * Monitors incoming notifications from WhatsApp, Messenger, Telegram, and SMS when the user
 * enables "Hands-Free Smart Notification Reader" in Control settings (default OFF).
 * Captures sender, message body, and any inline `RemoteInput` reply action.
 */
class JarvisNotificationListenerService : NotificationListenerService() {

    companion object {
        @Volatile
        private var activeListener: java.lang.ref.WeakReference<JarvisNotificationListenerService>? = null

        fun clearAllCancelableNotifications(): Boolean {
            val svc = activeListener?.get() ?: return false
            return runCatching {
                val active = svc.activeNotifications ?: return@runCatching false
                var cleared = 0
                for (sbn in active) {
                    val isOngoing = (sbn.notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
                    if (!sbn.isOngoing && !isOngoing && sbn.packageName != svc.packageName) {
                        svc.cancelNotification(sbn.key)
                        cleared++
                    }
                }
                if (cleared == 0) {
                    svc.cancelAllNotifications()
                }
                true
            }.getOrDefault(false)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var lastSignature: String = ""

    @Volatile
    private var lastSignatureTimeMs: Long = 0L

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeListener = java.lang.ref.WeakReference(this)
        NotificationReaderBridge.onServiceConnected()
        Log.i(TAG, "JarvisNotificationListenerService connected.")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        activeListener = null
        NotificationReaderBridge.onServiceDisconnected()
        Log.i(TAG, "JarvisNotificationListenerService disconnected.")
    }

    override fun onDestroy() {
        activeListener = null
        serviceScope.cancel()
        NotificationReaderBridge.onServiceDisconnected()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName?.lowercase(Locale.ROOT) ?: return
        if (pkg == packageName.lowercase(Locale.ROOT)) return

        val appInfo = resolveSupportedMessagingApp(pkg) ?: return
        val notification = sbn.notification ?: return

        // Skip ongoing calls/background service notifications and group summaries
        val flags = notification.flags
        if ((flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notification.extras ?: return
        val rawTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: return
        val rawBody = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: return

        val sender = rawTitle.trim()
        val message = rawBody.trim()
        if (sender.isBlank() || message.isBlank()) return
        if (isSystemNoiseMessage(message)) return

        // Deduplicate rapid notification refreshes from messaging apps
        val signature = "$pkg|$sender|$message"
        val now = System.currentTimeMillis()
        if (signature == lastSignature && (now - lastSignatureTimeMs) < 4_500L) {
            return
        }
        lastSignature = signature
        lastSignatureTimeMs = now

        val (replyAction, remoteInput) = findDirectReplyAction(notification)

        serviceScope.launch {
            val enabled = runCatching {
                JarvisPreferences(applicationContext).settingsFlow.first().smartNotificationReaderEnabled
            }.getOrDefault(false)
            if (!enabled) return@launch

            val item = IncomingMessageNotification(
                id = UUID.randomUUID().toString(),
                notificationKey = sbn.key,
                packageName = pkg,
                appNameEn = appInfo.first,
                appNameBn = appInfo.second,
                sender = sender.take(64),
                message = message.take(360),
                canDirectReply = replyAction != null && remoteInput != null,
                timestamp = now
            )
            NotificationReaderBridge.onIncomingMessage(item, replyAction, remoteInput)
        }
    }

    private fun resolveSupportedMessagingApp(pkgLower: String): Pair<String, String>? {
        return when (pkgLower) {
            "com.whatsapp", "com.whatsapp.w4b" -> "WhatsApp" to "হোয়াটসঅ্যাপ"
            "com.facebook.orca", "com.facebook.mlite" -> "Messenger" to "মেসেঞ্জার"
            "org.telegram.messenger", "org.telegram.messenger.web" -> "Telegram" to "টেলিগ্রাম"
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging",
            "com.android.mms",
            "com.android.messaging" -> "SMS" to "এসএমএস"
            else -> {
                val defaultSms = runCatching { Telephony.Sms.getDefaultSmsPackage(this) }
                    .getOrNull()?.lowercase(Locale.ROOT)
                if (!defaultSms.isNullOrBlank() && pkgLower == defaultSms) {
                    "SMS" to "এসএমএস"
                } else {
                    null
                }
            }
        }
    }

    private fun isSystemNoiseMessage(body: String): Boolean {
        val lower = body.lowercase(Locale.ROOT)
        return lower.contains("checking for new messages") ||
            lower.contains("new messages from") ||
            lower.contains("backup in progress") ||
            lower.contains("whatsapp web is currently active") ||
            lower.contains("calling") ||
            lower.contains("incoming voice call") ||
            lower.contains("incoming video call") ||
            lower.matches(Regex("^\\d+\\s+new\\s+messages?$"))
    }

    private fun findDirectReplyAction(
        notification: Notification
    ): Pair<Notification.Action?, RemoteInput?> {
        val actions = notification.actions ?: return null to null
        for (action in actions) {
            val inputs = action.remoteInputs ?: continue
            val input = inputs.firstOrNull { !it.resultKey.isNullOrBlank() }
            if (input != null && action.actionIntent != null) {
                return action to input
            }
        }
        return null to null
    }
}
