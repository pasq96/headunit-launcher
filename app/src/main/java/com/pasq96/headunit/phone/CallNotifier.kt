package com.pasq96.headunit.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.pasq96.headunit.R

/** Missed-call notification: tapping it opens the phone screen on the call log (see [DialActivity]). */
internal object CallNotifier {
    private const val CHANNEL = "missed_calls"
    private const val ID = 7101

    fun missed(ctx: Context, who: String) {
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.phone_missed_title), NotificationManager.IMPORTANCE_HIGH))
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(Intent.ACTION_VIEW).setClass(ctx, DialActivity::class.java).setType("vnd.android.cursor.dir/calls"),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.sym_call_missed)
                .setContentTitle(ctx.getString(R.string.phone_missed_title))
                .setContentText(who)
                .setCategory(Notification.CATEGORY_MISSED_CALL)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(ID, n)
        }
    }

    fun clear(ctx: Context) {
        runCatching { ctx.getSystemService(NotificationManager::class.java)?.cancel(ID) }
    }
}
