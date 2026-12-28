package com.marco.mlcontrol

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/** Campioni al secondo dell'audio dal vivo (uguale in MlServer). */
const val MIC_RATE = 16000

fun notification(ctx: Context, channel: String, title: String, text: String, high: Boolean = false): Notification {
    val nm = ctx.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel(channel, channel,
        if (high) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_LOW))
    val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    return Notification.Builder(ctx, channel).setSmallIcon(R.drawable.ic_fg).setContentTitle(title)
        .setContentText(text).setContentIntent(open).setAutoCancel(high).build()
}
