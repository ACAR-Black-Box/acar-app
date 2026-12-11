package io.github.acar_black_box.app.upload

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.acar_black_box.app.MainActivity
import io.github.acar_black_box.app.R

/**
 * The notification shown while the background work catches up: how many Segments wait, never the
 * server's name nor address. A channel of its own, silent and of low importance, that the user may
 * turn off in Android's settings.
 */
internal object UploadNotification {
    const val ID = 2
    private const val CHANNEL = "upload"

    fun create(context: Context, waiting: Int): Notification {
        NotificationManagerCompat.from(context).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.upload_notification_channel))
                .setShowBadge(false)
                .build(),
        )
        // The same intent as the launcher icon: brings the running app back as it was.
        val open = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.resources.getQuantityString(R.plurals.upload_notification, waiting, waiting))
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .build()
    }
}
