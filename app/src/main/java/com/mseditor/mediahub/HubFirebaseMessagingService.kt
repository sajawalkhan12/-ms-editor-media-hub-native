package com.mseditor.mediahub

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.net.HttpURLConnection
import java.net.URL

class HubFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        PushTokenRegistrar.register(applicationContext, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val type = data["type"].orEmpty()
        if (type != "message" && type != "post" && type != "login") return

        val username = data["sender_username"].orEmpty().ifBlank { "user" }
        val senderId = data["sender_id"].orEmpty()
        val avatarUrl = data["sender_avatar_url"].orEmpty()
        val messageId = data["message_id"].orEmpty()
        val postId = data["post_id"].orEmpty()
        val notificationKey = (messageId.ifBlank { postId.ifBlank { senderId } }).hashCode().let {
            if (it == 0) System.currentTimeMillis().toInt() else it
        }
        val body = data["body"].orEmpty().ifBlank {
            when (type) { "post" -> "@$username ne nayi post share ki hai."; "login" -> "Aapke account mein ek naye device se login hua."; else -> "Aapko naya message mila hai." }
        }
        val recipientId = data["recipient_id"].orEmpty()

        createNotificationChannel()
        val avatar = downloadAvatar(avatarUrl)
        val openTarget = Intent(this, MainActivity::class.java).apply {
            action = if (type == "message") "com.mseditor.mediahub.OPEN_MESSAGE_CHAT"
                else "com.mseditor.mediahub.OPEN_NOTIFICATION_PAGE"
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (type == "message") {
                putExtra("open_chat_user_id", senderId)
                putExtra("open_chat_username", username)
                putExtra("open_chat_avatar_url", avatarUrl)
                putExtra("open_chat_recipient_id", recipientId)
                putExtra("open_chat_message_id", messageId)
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            notificationKey,
            openTarget,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notificationTitle = when (type) { "post" -> "New post from @$username"; "login" -> "New login alert"; else -> "@$username" }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_message)
            .setContentTitle(notificationTitle)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setLargeIcon(avatar)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .build()

        try {
            NotificationManagerCompat.from(this).notify(notificationKey, notification)
        } catch (_: SecurityException) {
            // Android 13+ notification permission has not been granted.
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "All notifications",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Messages, login alerts, posts, and upload completion from MS Editor Media Hub"
                enableVibration(true)
                setShowBadge(true)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun downloadAvatar(url: String): Bitmap? {
        if (url.isBlank()) return null
        return runCatching {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 7000
                connection.readTimeout = 7000
                connection.inputStream.use { BitmapFactory.decodeStream(it) }
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

    companion object {
        private const val CHANNEL_ID = "ms_editor_direct_messages"

        fun showLocalNotification(context: Context, title: String, body: String, notificationId: Int = System.currentTimeMillis().toInt()) {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(NotificationChannel(
                    CHANNEL_ID, "All notifications", NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Messages, login alerts, posts, and upload completion from MS Editor Media Hub"
                    enableVibration(true)
                    setShowBadge(true)
                })
            }
            val intent = Intent(context, MainActivity::class.java).apply {
                action = "com.mseditor.mediahub.OPEN_NOTIFICATION_PAGE"
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pending = PendingIntent.getActivity(
                context, notificationId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_message)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .build()
            try { NotificationManagerCompat.from(context).notify(notificationId, notification) }
            catch (_: SecurityException) { }
        }
    }
}
