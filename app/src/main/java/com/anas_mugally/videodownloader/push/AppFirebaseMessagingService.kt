package com.anas_mugally.videodownloader.push

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.anas_mugally.videodownloader.R
import com.anas_mugally.videodownloader.data.AppTelemetry
import com.anas_mugally.videodownloader.download.DownloadNotifications
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class AppFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        AppTelemetry.logEvent("fcm_token_refreshed")
        AppTelemetry.subscribeDefaultTopics(applicationContext)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val title = message.notification?.title?.takeIf { it.isNotBlank() }
            ?: data["title"]?.takeIf { it.isNotBlank() }
            ?: getString(R.string.app_name)
        val body = message.notification?.body?.takeIf { it.isNotBlank() }
            ?: data["body"]?.takeIf { it.isNotBlank() }
            ?: return
        val deepLinkUrl = data["url"]?.trim()?.takeIf {
            it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
        }
        val targetScreen = data["screen"]?.trim()?.takeIf { it.isNotBlank() }

        AppTelemetry.logEvent(
            "fcm_message_received",
            mapOf("has_url" to (deepLinkUrl != null), "target_screen" to (targetScreen ?: "home")),
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        DownloadNotifications.createChannels(this)
        val notification = DownloadNotifications.announcement(
            context = this,
            title = title,
            body = body,
            targetScreen = targetScreen,
            deepLinkUrl = deepLinkUrl,
        )
        val id = DownloadNotifications.announcementNotificationId(message.messageId ?: "$title:$body")
        runCatching { NotificationManagerCompat.from(this).notify(id, notification) }
    }
}
