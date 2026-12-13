package org.andypandy.relay

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking

/**
 * Texts pushed from my other devices. They are shown and logged only, never forwarded again.
 * FCM calls both methods off the main thread, so blocking here is fine.
 */
class RelayMessagingService : FirebaseMessagingService() {
    // Still the token flow, on purpose: see DeviceAccount.
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onNewToken(token: String) {
        val app = applicationContext
        runBlocking {
            if (SettingsStore.get(app).devices.configured) {
                runCatching { DeviceAccount.register(app) }
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val text = pushedText(message.data) ?: return
        val app = applicationContext
        runBlocking {
            if (!showPushed(text, SettingsStore.get(app).devices)) {
                return@runBlocking
            }
            val now = System.currentTimeMillis()
            val entry = receivedEntry(Forwarder.newId(now), text, now)
            ActivityLog.add(app, entry)
            ReceivedTexts.post(app, entry.id, text)
        }
    }
}

/** The `Texts from my devices` notification: sender as title, the whole text expandable. */
object ReceivedTexts {
    private const val CHANNEL = "texts"

    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true
        }
        val permission = Manifest.permission.POST_NOTIFICATIONS
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    fun post(context: Context, id: Long, text: PushedText) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!canPost(context)) {
            return
        }
        val importance = NotificationManager.IMPORTANCE_HIGH
        val channel = NotificationChannel(CHANNEL, "Texts from my devices", importance)
        manager.createNotificationChannel(channel)
        val open = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_SCREEN, "activity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val tap = PendingIntent.getActivity(context, 1, open, flags)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(text.sender)
            .setContentText(text.body)
            .setStyle(Notification.BigTextStyle().bigText(text.body))
            .setSubText("From ${text.fromName}")
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        manager.notify(id.hashCode(), notification)
    }
}
