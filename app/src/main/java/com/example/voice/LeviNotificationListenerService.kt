package com.example.voice

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class IncomingAppMessage(
    val id: String,
    val appName: String,
    val packageName: String,
    val sender: String,
    val body: String,
    val timestampMs: Long
)

/**
 * Play-Store & Meta-Policy compliant opt-in Notification Listener.
 * Active ONLY if the user explicitly enables Notification Access in Android System Settings.
 * Keeps a short volatile in-memory buffer of recent messaging notifications so Levi AI can
 * read them aloud on request—never scrapes private app storage or uploads messages without consent.
 */
class LeviNotificationListenerService : NotificationListenerService() {

    companion object {
        private val SUPPORTED_PACKAGES = mapOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp",
            "com.instagram.android" to "Instagram",
            "com.facebook.katana" to "Facebook",
            "com.facebook.orca" to "Messenger",
            "com.google.android.apps.messaging" to "Messages"
        )

        private val _recentMessages = MutableStateFlow<List<IncomingAppMessage>>(emptyList())
        val recentMessages: StateFlow<List<IncomingAppMessage>> = _recentMessages.asStateFlow()

        fun isPermissionGranted(context: Context): Boolean {
            val enabledListeners = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val component = ComponentName(context, LeviNotificationListenerService::class.java)
            return enabledListeners.contains(component.flattenToString()) ||
                enabledListeners.contains(component.flattenToShortString())
        }

        fun clearBufferedMessages() {
            _recentMessages.value = emptyList()
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        val appLabel = SUPPORTED_PACKAGES[pkg] ?: return
        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val extras = notification.extras ?: return

        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val body = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()

        if (sender.isBlank() || body.isBlank()) return

        val entry = IncomingAppMessage(
            id = "${sbn.key}_${sbn.postTime}",
            appName = appLabel,
            packageName = pkg,
            sender = sender.take(80),
            body = body.take(400),
            timestampMs = sbn.postTime
        )

        val current = _recentMessages.value.filterNot { it.id == entry.id }
        _recentMessages.value = (listOf(entry) + current).take(25)
    }
}
