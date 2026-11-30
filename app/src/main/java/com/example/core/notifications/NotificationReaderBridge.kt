package com.example.core.notifications

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "NotificationReader"

data class IncomingMessageNotification(
    val id: String,
    val notificationKey: String,
    val packageName: String,
    val appNameEn: String,
    val appNameBn: String,
    val sender: String,
    val message: String,
    val canDirectReply: Boolean,
    val timestamp: Long = System.currentTimeMillis()
)

data class NotificationReaderUiState(
    val isServiceConnected: Boolean = false,
    val isAccessGrantedInSystem: Boolean = false,
    val activeIncoming: IncomingMessageNotification? = null,
    val pendingReplyDraft: String = "",
    val lastStatus: String = "Standby"
) {
    val isOperational: Boolean
        get() = isServiceConnected || isAccessGrantedInSystem
}

internal data class CachedReplyAction(
    val action: Notification.Action,
    val remoteInput: RemoteInput,
    val savedAtMs: Long = System.currentTimeMillis()
)

object NotificationReaderBridge {

    private val _state = MutableStateFlow(NotificationReaderUiState())
    val state: StateFlow<NotificationReaderUiState> = _state.asStateFlow()

    private val _incomingEvents = MutableSharedFlow<IncomingMessageNotification>(extraBufferCapacity = 8)
    val incomingEvents: SharedFlow<IncomingMessageNotification> = _incomingEvents.asSharedFlow()

    private val replyActions = ConcurrentHashMap<String, CachedReplyAction>()

    fun onServiceConnected() {
        _state.update {
            it.copy(
                isServiceConnected = true,
                isAccessGrantedInSystem = true,
                lastStatus = "Notification Listener Connected"
            )
        }
    }

    fun onServiceDisconnected() {
        replyActions.clear()
        _state.update {
            it.copy(
                isServiceConnected = false,
                lastStatus = "Notification Listener Disconnected"
            )
        }
    }

    fun refreshAccessStatus(context: Context): Boolean {
        val granted = isListenerEnabledInSettings(context)
        _state.update {
            it.copy(
                isAccessGrantedInSystem = granted,
                isServiceConnected = if (!granted) false else it.isServiceConnected
            )
        }
        return granted
    }

    fun isListenerEnabledInSettings(context: Context): Boolean {
        return try {
            val expected = ComponentName(context, JarvisNotificationListenerService::class.java).flattenToString()
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(flat)
            while (splitter.hasNext()) {
                val component = splitter.next()
                if (component.equals(expected, ignoreCase = true) ||
                    component.endsWith("/.core.notifications.JarvisNotificationListenerService", ignoreCase = true)
                ) {
                    return true
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    fun openNotificationAccessSettings(context: Context): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    internal fun onIncomingMessage(
        item: IncomingMessageNotification,
        replyAction: Notification.Action?,
        remoteInput: RemoteInput?
    ) {
        if (replyAction != null && remoteInput != null) {
            replyActions[item.notificationKey] = CachedReplyAction(replyAction, remoteInput)
            pruneExpiredActions()
        }
        _state.update {
            it.copy(
                activeIncoming = item,
                pendingReplyDraft = "",
                lastStatus = "${item.appNameEn} message from ${item.sender}"
            )
        }
        _incomingEvents.tryEmit(item)
    }

    fun updatePendingReplyDraft(draft: String) {
        _state.update { it.copy(pendingReplyDraft = draft) }
    }

    fun dismissActiveIncoming() {
        _state.update { it.copy(activeIncoming = null, pendingReplyDraft = "") }
    }

    /**
     * Sends an inline direct reply via the notification's `RemoteInput` action without opening
     * the messaging app. Returns (success, message).
     */
    fun sendDirectReply(
        context: Context,
        notificationKey: String,
        replyText: String
    ): Pair<Boolean, String> {
        val cleanReply = replyText.trim()
        if (cleanReply.isBlank()) {
            return false to "Reply text cannot be empty."
        }
        val cached = replyActions[notificationKey]
            ?: return false to "Direct reply action expired or unavailable for this notification."

        return try {
            val fillInIntent = Intent()
            val bundle = Bundle().apply {
                putCharSequence(cached.remoteInput.resultKey, cleanReply)
            }
            RemoteInput.addResultsToIntent(arrayOf(cached.remoteInput), fillInIntent, bundle)
            cached.action.actionIntent.send(context, 0, fillInIntent)
            replyActions.remove(notificationKey)
            _state.update {
                it.copy(
                    activeIncoming = null,
                    pendingReplyDraft = "",
                    lastStatus = "Inline reply sent"
                )
            }
            true to "Reply sent successfully."
        } catch (ce: PendingIntent.CanceledException) {
            Log.w(TAG, "Direct reply PendingIntent canceled", ce)
            replyActions.remove(notificationKey)
            false to "Notification was dismissed before reply could be sent."
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send inline RemoteInput reply", e)
            false to "Could not send inline reply: ${e.localizedMessage ?: "Unsupported"}"
        }
    }

    private fun pruneExpiredActions() {
        val cutoff = System.currentTimeMillis() - 15 * 60_000L
        replyActions.entries.removeIf { it.value.savedAtMs < cutoff }
    }
}
