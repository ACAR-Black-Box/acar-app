package io.github.acar_black_box.app.recorder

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
 * The notification shown while recording: a neutral title, a chronometer and a Stop action;
 * nothing about a server, sending or pairing (ADR 0001). Tapping it reopens the app.
 */
internal object RecordingNotification {
    const val ID = 1
    private const val CHANNEL = "recording"

    /** @param startedAtMillis when the Recording started, by the phone's clock, for the chronometer. */
    fun create(context: Context, startedAtMillis: Long): Notification {
        NotificationManagerCompat.from(context).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.notification_channel))
                .setShowBadge(false)
                .build(),
        )
        // The same intent as the launcher icon: brings the running app back as it was.
        val open = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
        val stop = Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_STOP)
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notification_title))
            .setWhen(startedAtMillis)
            .setUsesChronometer(true)
            .setShowWhen(true)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .addAction(
                0,
                context.getString(R.string.notification_stop),
                PendingIntent.getService(context, 0, stop, PendingIntent.FLAG_IMMUTABLE),
            )
            .build()
    }
}
