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

/** `Tell me when a forward fails`: one notification per entry, never with sender or body. */
object Alerts {
    private const val CHANNEL = "failures"

    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true
        }
        val permission = Manifest.permission.POST_NOTIFICATIONS
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    /** Call after a delivery of entry [id] ended as failed. Never throws. */
    suspend fun failed(context: Context, id: Long) {
        try {
            if (!SettingsStore.get(context).notifyFailures || !canPost(context)) {
                return
            }
            var reason: String? = null
            val now = System.currentTimeMillis()
            ActivityLog.update(context, id) { entry ->
                val text = failureText(entry, now)
                if (entry.notified || text == null) {
                    entry
                } else {
                    reason = text
                    entry.copy(notified = true)
                }
            }
            post(context, id, reason ?: return)
        } catch (e: Exception) {
            // A notification is a courtesy; the entry already shows the failure.
        }
    }

    private fun post(context: Context, id: Long, reason: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val importance = NotificationManager.IMPORTANCE_DEFAULT
        val channel = NotificationChannel(CHANNEL, "Failed forwards", importance)
        manager.createNotificationChannel(channel)
        val open = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_SCREEN, "activity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val tap = PendingIntent.getActivity(context, 0, open, flags)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Relay could not forward a text")
            .setContentText(reason)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        if (canPost(context)) {
            manager.notify(id.hashCode(), notification)
        }
    }
}
