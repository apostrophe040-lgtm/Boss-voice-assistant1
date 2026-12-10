package com.bossvoice.assistant

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Optional: lets "read my notifications" answer with the last few titles. */
class NotifListener : NotificationListenerService() {

    companion object {
        @Volatile private var recent: List<String> = emptyList()

        fun summary(): String =
            if (recent.isEmpty()) {
                "No notifications, or notification access is not granted for Boss Voice"
            } else {
                "You have ${recent.size} notifications: " + recent.take(5).joinToString(", ")
            }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val n = sbn ?: return
        if (n.packageName == packageName) return
        val title = n.notification.extras?.getCharSequence("android.title")?.toString() ?: return
        recent = (listOf("$title from ${n.packageName}") + recent).take(10)
    }
}
