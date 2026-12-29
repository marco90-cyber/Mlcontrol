package com.marco.mlcontrol

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.RingtoneManager

/** Campioni al secondo dell'audio dal vivo (uguale in MlServer). */
const val MIC_RATE = 16000

/** Canale che suona come una sveglia, anche col telefono in silenzioso. */
const val URGENT = "Avvisi urgenti"

fun notification(
    ctx: Context, channel: String, title: String, text: String, high: Boolean = false, picture: Bitmap? = null
): Notification {
    val nm = ctx.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel(channel, channel,
        if (high) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_LOW).apply {
        if (channel == URGENT) {
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            )
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 500, 250, 500, 250, 500)
        }
    })
    val intent = Intent(ctx, MainActivity::class.java)
    if (high) intent.putExtra("page", "alerts")
    val open = PendingIntent.getActivity(ctx, if (high) 1 else 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    return Notification.Builder(ctx, channel).setSmallIcon(R.drawable.ic_mono).setContentTitle(title)
        .setContentText(text).setContentIntent(open).setAutoCancel(high)
        .setStyle(if (picture == null) Notification.BigTextStyle().bigText(text) else Notification.BigPictureStyle().bigPicture(picture).setSummaryText(text))
        .build()
}
