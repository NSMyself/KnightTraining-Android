package com.knightindustries.knighttraining.debug

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.knightindustries.knighttraining.R

/**
 * The debug menu's "Send a test reminder" (iOS `sendTestNotification`). Posted at once on the
 * reminders' channel: Android shows it over a foreground app too, so there's no need for iOS's
 * five-second delay.
 */
object DebugNotifications {
    fun sendTest(context: Context) {
        val channel = NotificationChannel("training_reminders", context.getString(R.string.reminder_channel), NotificationManager.IMPORTANCE_DEFAULT)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = NotificationCompat.Builder(context, "training_reminders")
            .setSmallIcon(R.drawable.ic_stat_session)
            .setContentTitle("Test reminder")
            .setContentText("Reminders can reach you.")
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(99, notification)
        } catch (denied: SecurityException) {
            // Notifications are off; the readout says so.
        }
    }
}
