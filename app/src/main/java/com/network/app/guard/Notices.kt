package com.network.app.guard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.network.app.R

object Notices {
    const val GUARD_ID = 7001          // Network's own notifications use low numbers
    const val TAKEN_OVER_ID = 7002
    const val PLAN_ID = 7003
    /** Plus the app's UID: one notice per app. */
    const val APP_ID = 1_000_000
    private const val GUARD = "guard"
    private const val ALERTS = "alerts"

    fun createChannels(c: Context) {
        c.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(GUARD, "Guard status", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
                NotificationChannel(ALERTS, "Alerts", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Data limits, newly installed apps, and when blocking stops" },
            )
        )
    }

    fun open(c: Context): PendingIntent = PendingIntent.getActivity(
        c, 0, Intent(c, GuardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun guard(c: Context, s: Status): Notification = NotificationCompat.Builder(c, GUARD)
        .setSmallIcon(R.drawable.ic_shield).setContentTitle(s.title).setContentText(s.detail)
        .setStyle(NotificationCompat.BigTextStyle().bigText(s.detail))
        .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setContentIntent(open(c))
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .addAction(0, "Turn off", PendingIntent.getService(c, 1, Intent(c, GuardService::class.java).setAction(GuardService.ACTION_OFF), PendingIntent.FLAG_IMMUTABLE))
        .build()

    /** Does nothing if the user didn't allow notifications. */
    fun alert(c: Context, id: Int, title: String, text: String) {
        val n = NotificationCompat.Builder(c, ALERTS).setSmallIcon(R.drawable.ic_shield).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(open(c)).build()
        post(c, id, n)
    }

    fun post(c: Context, id: Int, n: Notification) {
        try { c.getSystemService(NotificationManager::class.java).notify(id, n) } catch (_: Exception) {}
    }

    fun cancel(c: Context, id: Int) = c.getSystemService(NotificationManager::class.java).cancel(id)
}
