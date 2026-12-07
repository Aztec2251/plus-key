package com.pluskey.service

import android.service.notification.NotificationListenerService

/** Exists only so the app is allowed to see and control media sessions. Reads no notifications. */
class MediaListener : NotificationListenerService()
