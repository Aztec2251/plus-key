package com.pluskey.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.pluskey.flow.FlowEngine

/**
 * Gives the app access to media sessions. Notifications are only looked at when a flow uses
 * the "Notification posted" trigger or the notification blocks.
 */
class MediaListener : NotificationListenerService() {
    companion object { @Volatile var instance: MediaListener? = null }

    override fun onListenerConnected() { instance = this }
    override fun onListenerDisconnected() { instance = null }
    override fun onDestroy() { instance = null; super.onDestroy() }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName || sbn.isOngoing) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (!FlowEngine.isListening("t_notification")) return
        val x = n.extras
        FlowEngine.emit("t_notification", mapOf(
            "notif_app" to sbn.packageName,
            "notif_title" to (x.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""),
            "notif_text" to (x.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: x.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty(),
        ))
    }
}
